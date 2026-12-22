package com.koda.dev.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.koda.dev.core.ai.ModelFetcher
import com.koda.dev.core.ai.stt.MoonshineDownloadState
import com.koda.dev.core.ai.stt.MoonshineModelManager
import com.koda.dev.core.data.DefaultGitConfigPreferencesRepository
import com.koda.dev.core.data.GitConfigPreferencesRepository
import com.koda.dev.core.data.ProjectDao
import com.koda.dev.core.data.SettingsRepository
import com.koda.dev.core.data.SttPreferencesRepository
import com.koda.dev.core.model.SttEngine
import com.koda.dev.core.data.skills.GitHubSkillInstaller
import com.koda.dev.core.data.skills.SkillManagerDelegate
import com.koda.dev.core.data.skills.WorkspaceSkillDiscovery
import com.koda.dev.core.files.FileProjectFileSystem
import com.koda.dev.core.model.AntirouteConnectionConfig
import com.koda.dev.core.model.AntirouteQrParser
import com.koda.dev.core.model.CuratedSkillEntry
import com.koda.dev.core.model.GitGlobalConfig
import com.koda.dev.core.model.GitHostCredentialMeta
import com.koda.dev.core.model.GitHubRepoSearchResult
import com.koda.dev.core.model.GitRepoStatus
import com.koda.dev.core.model.GitSshKeyInfo
import com.koda.dev.core.model.InstalledSkill
import com.koda.dev.core.model.PopularProvider
import com.koda.dev.core.model.PopularProviders
import com.koda.dev.core.model.ProviderConfig
import com.koda.dev.core.model.ProviderType
import com.koda.dev.core.model.SkillManagerUiState
import com.koda.dev.core.model.SkillScope
import com.koda.dev.core.data.sync.CloudSyncManager
import com.koda.dev.core.data.sync.GitHubDeviceCodeResponse
import com.koda.dev.core.data.sync.GitHubDevicePollResult
import com.koda.dev.core.data.sync.NoOpCloudSyncManager
import com.koda.dev.core.data.sync.SyncAccountInfo
import com.koda.dev.core.data.web.WebSearchPreferencesRepository
import com.koda.dev.core.model.WebSearchEngine
import com.koda.dev.core.terminal.GitEnvironmentManager
import com.koda.dev.core.terminal.SshKeyGenerator
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class ProviderUiModel(
    val id: String,
    val name: String,
    val providerType: ProviderType,
    val baseUrl: String,
    val model: String,
    val isDefault: Boolean,
    val hasApiKey: Boolean,
    val apiKey: String = "",
    val temperature: Float = 0.7f,
    val maxTokens: Int = 4096,
    val systemPrompt: String? = null
)

data class ProviderEditorState(
    val isOpen: Boolean = false,
    val isEditing: Boolean = false,
    val providerId: String = "",
    val name: String = "",
    val providerType: ProviderType = ProviderType.OPENAI_COMPATIBLE,
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "",
    val isDefault: Boolean = true,
    val availableModels: List<String> = emptyList(),
    val isFetchingModels: Boolean = false,
    val modelFetchError: String? = null,
    val connectionTestSuccess: Boolean? = null,
    val connectionTestMessage: String? = null,
    val selectedTemplateId: String = "openai"
)

enum class SyncAction {
    SYNC,
    RESTORE
}

data class GitHubDeviceAuthState(
    val isAuthorizing: Boolean = false,
    val userCode: String? = null,
    val verificationUri: String? = null,
    val isPolling: Boolean = false,
    val error: String? = null
)

data class GitProjectOption(
    val id: String,
    val name: String,
    val path: String
)

data class GitSettingsUiState(
    val globalConfig: GitGlobalConfig = GitGlobalConfig(),
    val credentials: List<GitHostCredentialMeta> = emptyList(),
    val sshKeyInfo: GitSshKeyInfo? = null,
    val projects: List<GitProjectOption> = emptyList(),
    val selectedProjectId: String? = null,
    val selectedRepoStatus: GitRepoStatus? = null,
    val isSshClientInstalled: Boolean = true,
    val isInstallingSshClient: Boolean = false,
    val sshInstallStatus: String? = null,
    val isBusy: Boolean = false
)

data class SettingsUiState(
    val providers: List<ProviderUiModel> = emptyList(),
    val activeProvider: ProviderUiModel? = null,
    val editorState: ProviderEditorState = ProviderEditorState(),
    val globalSystemPrompt: String = "",
    val globalTemperature: Float = 0.7f,
    val globalMaxTokens: String = "4096",
    val isSaving: Boolean = false,
    val userMessage: String? = null,
    val isErrorMessage: Boolean = false,
    val syncAccount: SyncAccountInfo = SyncAccountInfo(),
    val isSyncing: Boolean = false,
    val syncError: String? = null,
    val isConnectDialogOpen: Boolean = false,
    val isPassphrasePromptOpen: Boolean = false,
    val pendingSyncAction: SyncAction? = null,
    val isBackupDialogOpen: Boolean = false,
    val backupExportText: String? = null,
    val deviceAuthState: GitHubDeviceAuthState = GitHubDeviceAuthState(),
    val terminalFontSizeSp: Int = 14,
    val webSearchEnabled: Boolean = true,
    val webSearchEngine: WebSearchEngine = WebSearchEngine.DUCKDUCKGO,
    val searxngUrl: String = "",
    val searchApiKey: String = "",
    val git: GitSettingsUiState = GitSettingsUiState(),
    val globalSkills: SkillManagerUiState = SkillManagerUiState(scope = SkillScope.GLOBAL),
    val sttEngine: SttEngine = SttEngine.SYSTEM,
    val moonshineDownloadState: MoonshineDownloadState = MoonshineDownloadState.NotDownloaded
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val modelFetcher: ModelFetcher,
    private val cloudSyncManager: CloudSyncManager,
    private val webSearchPreferencesRepository: WebSearchPreferencesRepository? = null,
    private val gitConfigRepository: GitConfigPreferencesRepository? = null,
    private val gitEnvironmentManager: GitEnvironmentManager? = null,
    private val projectDao: ProjectDao? = null,
    private val skillInstaller: GitHubSkillInstaller? = null,
    private val skillDiscovery: WorkspaceSkillDiscovery? = null,
    private val sttPreferencesRepository: SttPreferencesRepository? = null,
    private val moonshineModelManager: MoonshineModelManager? = null
) : ViewModel() {

    var ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO
    private var cachedPassphrase: String? = null
    private var deviceAuthJob: Job? = null

    constructor(
        settingsRepository: SettingsRepository,
        modelFetcher: ModelFetcher,
        ioDispatcher: kotlinx.coroutines.CoroutineDispatcher
    ) : this(settingsRepository, modelFetcher, NoOpCloudSyncManager(), null) {
        this.ioDispatcher = ioDispatcher
    }

    constructor(
        settingsRepository: SettingsRepository,
        modelFetcher: ModelFetcher,
        ioDispatcher: kotlinx.coroutines.CoroutineDispatcher,
        cloudSyncManager: CloudSyncManager
    ) : this(settingsRepository, modelFetcher, cloudSyncManager, null) {
        this.ioDispatcher = ioDispatcher
    }

    constructor(
        settingsRepository: SettingsRepository,
        modelFetcher: ModelFetcher,
        ioDispatcher: kotlinx.coroutines.CoroutineDispatcher,
        cloudSyncManager: CloudSyncManager,
        gitConfigRepository: GitConfigPreferencesRepository?,
        gitEnvironmentManager: GitEnvironmentManager?,
        projectDao: ProjectDao?
    ) : this(
        settingsRepository = settingsRepository,
        modelFetcher = modelFetcher,
        cloudSyncManager = cloudSyncManager,
        webSearchPreferencesRepository = null,
        gitConfigRepository = gitConfigRepository,
        gitEnvironmentManager = gitEnvironmentManager,
        projectDao = projectDao
    ) {
        this.ioDispatcher = ioDispatcher
    }

    private val _state = MutableStateFlow(
        SettingsUiState(
            terminalFontSizeSp = settingsRepository.getTerminalFontSize(),
            webSearchEnabled = webSearchPreferencesRepository?.isSearchEnabled() ?: true,
            webSearchEngine = webSearchPreferencesRepository?.getSearchEngine() ?: WebSearchEngine.DUCKDUCKGO,
            searxngUrl = webSearchPreferencesRepository?.getSearxngUrl() ?: "",
            searchApiKey = webSearchPreferencesRepository?.let { repo ->
                repo.getApiKey(repo.getSearchEngine())
            } ?: "",
            git = GitSettingsUiState(
                globalConfig = gitConfigRepository?.getGlobalConfig() ?: GitGlobalConfig(),
                credentials = gitConfigRepository?.getCredentialsMeta() ?: emptyList(),
                sshKeyInfo = gitConfigRepository?.getSshKeyInfo()
            ),
            sttEngine = sttPreferencesRepository?.getEngine() ?: SttEngine.SYSTEM
        )
    )
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    private val skillDelegate: SkillManagerDelegate? by lazy {
        val installer = skillInstaller
        val discovery = skillDiscovery
        if (installer != null && discovery != null) {
            SkillManagerDelegate(
                scope = SkillScope.GLOBAL,
                installer = installer,
                discovery = discovery,
                coroutineScope = viewModelScope,
                ioDispatcher = ioDispatcher,
                projectDirProvider = { null }
            )
        } else {
            null
        }
    }

    init {
        observeProviders()
        observeSyncAccount()
        observeTerminalFontSize()
        observeWebSearchPreferences()
        observeGitState()
        observeGlobalSkills()
        observeSttState()
    }

    private fun observeSttState() {
        sttPreferencesRepository?.let { repo ->
            viewModelScope.launch {
                repo.engineFlow.collect { engine ->
                    _state.update { it.copy(sttEngine = engine) }
                }
            }
        }
        moonshineModelManager?.let { mgr ->
            viewModelScope.launch(ioDispatcher) {
                mgr.refreshStatus()
            }
            viewModelScope.launch {
                mgr.downloadState.collect { dlState ->
                    _state.update { it.copy(moonshineDownloadState = dlState) }
                }
            }
        }
    }

    private fun observeGlobalSkills() {
        viewModelScope.launch {
            val delegate = skillDelegate ?: return@launch
            delegate.refreshInstalled()
            delegate.state.collect { skillState ->
                _state.update { it.copy(globalSkills = skillState) }
            }
        }
    }

    private fun observeWebSearchPreferences() {
        val repo = webSearchPreferencesRepository ?: return
        viewModelScope.launch {
            repo.searchEnabledFlow.collect { enabled ->
                _state.value = _state.value.copy(webSearchEnabled = enabled)
            }
        }
        viewModelScope.launch {
            repo.searchEngineFlow.collect { engine ->
                val key = repo.getApiKey(engine) ?: ""
                _state.value = _state.value.copy(webSearchEngine = engine, searchApiKey = key)
            }
        }
        viewModelScope.launch {
            repo.searxngUrlFlow.collect { url ->
                _state.value = _state.value.copy(searxngUrl = url)
            }
        }
    }

    private fun observeTerminalFontSize() {
        viewModelScope.launch {
            settingsRepository.getTerminalFontSizeFlow().collect { sizeSp ->
                _state.value = _state.value.copy(terminalFontSizeSp = sizeSp)
            }
        }
    }

    fun updateTerminalFontSize(newSizeSp: Int) {
        _state.value = _state.value.copy(terminalFontSizeSp = newSizeSp)
        viewModelScope.launch {
            settingsRepository.saveTerminalFontSize(newSizeSp)
        }
    }

    fun updateWebSearchEnabled(enabled: Boolean) {
        _state.value = _state.value.copy(webSearchEnabled = enabled)
        viewModelScope.launch(ioDispatcher) {
            webSearchPreferencesRepository?.setSearchEnabled(enabled)
        }
    }

    fun updateWebSearchEngine(engine: WebSearchEngine) {
        viewModelScope.launch(ioDispatcher) {
            webSearchPreferencesRepository?.setSearchEngine(engine)
            val key = webSearchPreferencesRepository?.getApiKey(engine) ?: ""
            _state.value = _state.value.copy(webSearchEngine = engine, searchApiKey = key)
        }
    }

    fun updateSearxngUrl(url: String) {
        _state.value = _state.value.copy(searxngUrl = url)
        viewModelScope.launch(ioDispatcher) {
            webSearchPreferencesRepository?.setSearxngUrl(url)
        }
    }

    fun saveSearchApiKey(engine: WebSearchEngine, apiKey: String) {
        viewModelScope.launch(ioDispatcher) {
            webSearchPreferencesRepository?.setApiKey(engine, apiKey)
            _state.value = _state.value.copy(
                searchApiKey = apiKey,
                userMessage = "Search key saved for ${engine.displayName}"
            )
        }
    }

    private fun observeSyncAccount() {
        viewModelScope.launch {
            cloudSyncManager.accountInfo.collect { accountInfo ->
                _state.value = _state.value.copy(syncAccount = accountInfo)
            }
        }
    }

    private fun observeProviders() {
        viewModelScope.launch {
            combine(
                settingsRepository.getAllProvidersFlow(),
                settingsRepository.getActiveProviderFlow()
            ) { allConfigs, activeConfig ->
                val uiList = allConfigs.map { config ->
                    val key = settingsRepository.getApiKey(config.id) ?: ""
                    ProviderUiModel(
                        id = config.id,
                        name = config.name,
                        providerType = config.providerType,
                        baseUrl = config.baseUrl,
                        model = config.model,
                        isDefault = config.isDefault,
                        hasApiKey = key.isNotBlank(),
                        apiKey = key,
                        temperature = config.temperature,
                        maxTokens = config.maxTokens,
                        systemPrompt = config.systemPrompt
                    )
                }
                val activeUi = uiList.firstOrNull { it.isDefault } ?: uiList.firstOrNull()
                Pair(uiList, activeUi)
            }.collect { (uiList, activeUi) ->
                _state.value = _state.value.copy(
                    providers = uiList,
                    activeProvider = activeUi,
                    globalTemperature = activeUi?.temperature ?: _state.value.globalTemperature,
                    globalMaxTokens = (activeUi?.maxTokens ?: 4096).toString(),
                    globalSystemPrompt = activeUi?.systemPrompt ?: _state.value.globalSystemPrompt
                )
            }
        }
    }

    fun setActiveProvider(providerId: String) {
        viewModelScope.launch {
            try {
                settingsRepository.setActiveProvider(providerId)
                val name = _state.value.providers.firstOrNull { it.id == providerId }?.name ?: providerId
                _state.value = _state.value.copy(
                    userMessage = "Active provider set to $name",
                    isErrorMessage = false
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    userMessage = "Failed to activate provider: ${e.message}",
                    isErrorMessage = true
                )
            }
        }
    }

    fun quickSelectModel(providerId: String, newModel: String) {
        viewModelScope.launch {
            val provider = settingsRepository.getProvider(providerId) ?: return@launch
            settingsRepository.saveProvider(provider.copy(model = newModel))
            _state.value = _state.value.copy(
                userMessage = "Model set to $newModel",
                isErrorMessage = false
            )
        }
    }

    fun openAddProviderDialog(preset: PopularProvider = PopularProviders.KILO_FREE) {
        val hasExisting = _state.value.providers.isNotEmpty()
        val templateId = preset.id
        val generatedId = if (preset.isCustom) "custom_${System.currentTimeMillis()}" else preset.id
        // If a provider with preset.id already exists, suffix timestamp to allow multiple instances
        val finalId = if (_state.value.providers.any { it.id == generatedId }) {
            "${preset.id}_${System.currentTimeMillis() % 10000}"
        } else {
            generatedId
        }

        _state.value = _state.value.copy(
            editorState = ProviderEditorState(
                isOpen = true,
                isEditing = false,
                providerId = finalId,
                name = preset.name,
                providerType = preset.providerType,
                baseUrl = preset.defaultBaseUrl,
                apiKey = "",
                model = preset.defaultModel,
                isDefault = !hasExisting,
                availableModels = preset.fallbackModels,
                isFetchingModels = false,
                modelFetchError = null,
                connectionTestSuccess = null,
                connectionTestMessage = null,
                selectedTemplateId = templateId
            )
        )
    }

    fun selectPresetTemplate(preset: PopularProvider) {
        val current = _state.value.editorState
        val generatedId = if (preset.isCustom) "custom_${System.currentTimeMillis()}" else preset.id
        val finalId = if (!current.isEditing && _state.value.providers.any { it.id == generatedId }) {
            "${preset.id}_${System.currentTimeMillis() % 10000}"
        } else if (!current.isEditing) {
            generatedId
        } else {
            current.providerId
        }

        _state.value = _state.value.copy(
            editorState = current.copy(
                providerId = finalId,
                name = if (!current.isEditing) preset.name else current.name,
                providerType = preset.providerType,
                baseUrl = preset.defaultBaseUrl,
                model = preset.defaultModel,
                availableModels = preset.fallbackModels,
                selectedTemplateId = preset.id,
                connectionTestSuccess = null,
                connectionTestMessage = null,
                modelFetchError = null
            )
        )
    }

    fun applyScannedAntirouteConfig(config: AntirouteConnectionConfig) {
        val hasExisting = _state.value.providers.isNotEmpty()
        val template = PopularProviders.ANTIROUTE
        val finalId = if (_state.value.providers.any { it.id == "antiroute" }) {
            "antiroute_${System.currentTimeMillis() % 10000}"
        } else {
            "antiroute"
        }

        val initialModels = (listOf(config.model) + template.fallbackModels).distinct()

        _state.value = _state.value.copy(
            editorState = ProviderEditorState(
                isOpen = true,
                isEditing = false,
                providerId = finalId,
                name = config.name.ifBlank { template.name },
                providerType = ProviderType.ANTIROUTE,
                baseUrl = config.baseUrl,
                apiKey = config.apiKey,
                model = config.model,
                isDefault = !hasExisting || _state.value.providers.isEmpty(),
                availableModels = initialModels,
                isFetchingModels = false,
                modelFetchError = null,
                connectionTestSuccess = null,
                connectionTestMessage = null,
                selectedTemplateId = "antiroute"
            ),
            userMessage = "Antiroute tunnel connected: ${config.baseUrl}",
            isErrorMessage = false
        )

        fetchModelsForEditor()
    }

    fun onQrCodeScanned(rawText: String): Boolean {
        val result = AntirouteQrParser.parse(rawText)
        return if (result.isSuccess) {
            val config = result.getOrThrow()
            applyScannedAntirouteConfig(config)
            true
        } else {
            _state.value = _state.value.copy(
                userMessage = "Failed to parse QR code: ${result.exceptionOrNull()?.message}",
                isErrorMessage = true
            )
            false
        }
    }

    fun openEditProviderDialog(provider: ProviderUiModel) {
        viewModelScope.launch {
            val key = settingsRepository.getApiKey(provider.id) ?: ""
            val matchedTemplate = PopularProviders.findById(provider.id)
                ?: PopularProviders.allPopular.firstOrNull { it.defaultBaseUrl == provider.baseUrl }
                ?: PopularProviders.CUSTOM

            val initialModels = matchedTemplate.fallbackModels.toMutableList()
            if (provider.model.isNotBlank() && !initialModels.contains(provider.model)) {
                initialModels.add(0, provider.model)
            }

            _state.value = _state.value.copy(
                editorState = ProviderEditorState(
                    isOpen = true,
                    isEditing = true,
                    providerId = provider.id,
                    name = provider.name,
                    providerType = provider.providerType,
                    baseUrl = provider.baseUrl,
                    apiKey = key,
                    model = provider.model,
                    isDefault = provider.isDefault,
                    availableModels = initialModels,
                    isFetchingModels = false,
                    modelFetchError = null,
                    connectionTestSuccess = null,
                    connectionTestMessage = null,
                    selectedTemplateId = matchedTemplate.id
                )
            )
        }
    }

    fun updateEditorName(name: String) {
        _state.value = _state.value.copy(
            editorState = _state.value.editorState.copy(name = name)
        )
    }

    fun updateEditorBaseUrl(url: String) {
        _state.value = _state.value.copy(
            editorState = _state.value.editorState.copy(
                baseUrl = url,
                connectionTestSuccess = null,
                connectionTestMessage = null,
                modelFetchError = null
            )
        )
    }

    fun updateEditorApiKey(key: String) {
        _state.value = _state.value.copy(
            editorState = _state.value.editorState.copy(
                apiKey = key,
                connectionTestSuccess = null,
                connectionTestMessage = null,
                modelFetchError = null
            )
        )
    }

    fun updateEditorModel(model: String) {
        _state.value = _state.value.copy(
            editorState = _state.value.editorState.copy(model = model)
        )
    }

    fun updateEditorProviderType(type: ProviderType) {
        _state.value = _state.value.copy(
            editorState = _state.value.editorState.copy(providerType = type)
        )
    }

    fun updateEditorIsDefault(isDefault: Boolean) {
        _state.value = _state.value.copy(
            editorState = _state.value.editorState.copy(isDefault = isDefault)
        )
    }

    fun closeEditor() {
        _state.value = _state.value.copy(
            editorState = _state.value.editorState.copy(isOpen = false)
        )
    }

    fun fetchModelsForEditor() {
        val editor = _state.value.editorState
        val cleanUrl = editor.baseUrl.trim().trimEnd('/')
        if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
            _state.value = _state.value.copy(
                editorState = editor.copy(
                    modelFetchError = "Base URL must start with http:// or https://",
                    connectionTestSuccess = false,
                    connectionTestMessage = "Invalid URL"
                )
            )
            return
        }

        _state.value = _state.value.copy(
            editorState = editor.copy(
                isFetchingModels = true,
                modelFetchError = null,
                connectionTestSuccess = null,
                connectionTestMessage = null
            )
        )

        viewModelScope.launch(ioDispatcher) {
            val result = modelFetcher.fetchModels(
                baseUrl = cleanUrl,
                apiKey = editor.apiKey,
                providerType = editor.providerType
            )

            result.fold(
                onSuccess = { models ->
                    val chosenModel = if (models.contains(editor.model)) {
                        editor.model
                    } else if (editor.model.isNotBlank()) {
                        editor.model
                    } else {
                        models.firstOrNull() ?: ""
                    }

                    _state.value = _state.value.copy(
                        editorState = _state.value.editorState.copy(
                            isFetchingModels = false,
                            availableModels = models,
                            model = chosenModel,
                            modelFetchError = null,
                            connectionTestSuccess = true,
                            connectionTestMessage = "Connection verified! Fetched ${models.size} models from endpoint."
                        )
                    )
                },
                onFailure = { error ->
                    val fallback = PopularProviders.findById(editor.selectedTemplateId)?.fallbackModels
                        ?: editor.availableModels

                    _state.value = _state.value.copy(
                        editorState = _state.value.editorState.copy(
                            isFetchingModels = false,
                            availableModels = fallback,
                            modelFetchError = error.message ?: "Failed to fetch models",
                            connectionTestSuccess = false,
                            connectionTestMessage = error.message ?: "Connection test failed"
                        )
                    )
                }
            )
        }
    }

    fun saveProviderFromEditor() {
        val editor = _state.value.editorState
        val trimmedName = editor.name.trim()
        val trimmedUrl = editor.baseUrl.trim().trimEnd('/')

        if (trimmedName.isBlank()) {
            _state.value = _state.value.copy(
                userMessage = "Provider name cannot be empty",
                isErrorMessage = true
            )
            return
        }

        if (!trimmedUrl.startsWith("http://") && !trimmedUrl.startsWith("https://")) {
            _state.value = _state.value.copy(
                userMessage = "Base URL must start with http:// or https://",
                isErrorMessage = true
            )
            return
        }

        val chosenModel = editor.model.trim().ifBlank {
            editor.availableModels.firstOrNull() ?: ""
        }

        viewModelScope.launch {
            _state.value = _state.value.copy(isSaving = true)
            try {
                val config = ProviderConfig(
                    id = editor.providerId,
                    providerType = editor.providerType,
                    name = trimmedName,
                    model = chosenModel,
                    baseUrl = trimmedUrl,
                    temperature = _state.value.globalTemperature,
                    maxTokens = _state.value.globalMaxTokens.toIntOrNull() ?: 4096,
                    systemPrompt = _state.value.globalSystemPrompt.ifBlank { null },
                    isDefault = editor.isDefault
                )

                settingsRepository.saveProvider(config, apiKey = editor.apiKey)

                if (editor.isDefault) {
                    settingsRepository.setActiveProvider(config.id)
                }

                _state.value = _state.value.copy(
                    isSaving = false,
                    editorState = editor.copy(isOpen = false),
                    userMessage = "Saved provider '$trimmedName'",
                    isErrorMessage = false
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    isSaving = false,
                    userMessage = "Failed to save provider: ${e.message}",
                    isErrorMessage = true
                )
            }
        }
    }

    fun deleteProvider(providerId: String) {
        viewModelScope.launch {
            try {
                settingsRepository.deleteProviderById(providerId)
                _state.value = _state.value.copy(
                    userMessage = "Provider deleted",
                    isErrorMessage = false
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    userMessage = "Failed to delete: ${e.message}",
                    isErrorMessage = true
                )
            }
        }
    }

    fun updateGlobalTemperature(temp: Float) {
        val rounded = Math.round(temp * 100f) / 100f
        _state.value = _state.value.copy(globalTemperature = rounded)
        syncActiveProviderPreferences(temp = rounded)
    }

    fun updateGlobalMaxTokens(tokens: String) {
        _state.value = _state.value.copy(globalMaxTokens = tokens)
        val intVal = tokens.toIntOrNull() ?: 4096
        syncActiveProviderPreferences(tokens = intVal)
    }

    fun updateGlobalSystemPrompt(prompt: String) {
        _state.value = _state.value.copy(globalSystemPrompt = prompt)
        syncActiveProviderPreferences(prompt = prompt)
    }

    private fun syncActiveProviderPreferences(
        temp: Float? = null,
        tokens: Int? = null,
        prompt: String? = null
    ) {
        viewModelScope.launch {
            val active = settingsRepository.getActiveProvider() ?: return@launch
            val updated = active.copy(
                temperature = temp ?: active.temperature,
                maxTokens = tokens ?: active.maxTokens,
                systemPrompt = prompt ?: active.systemPrompt
            )
            settingsRepository.saveProvider(updated)
        }
    }

    fun dismissUserMessage() {
        _state.value = _state.value.copy(userMessage = null)
    }

    fun openConnectSyncDialog() {
        _state.value = _state.value.copy(
            isConnectDialogOpen = true,
            syncError = null,
            deviceAuthState = GitHubDeviceAuthState()
        )
    }

    fun closeConnectSyncDialog() {
        cancelGitHubDeviceFlow()
        _state.value = _state.value.copy(
            isConnectDialogOpen = false,
            syncError = null,
            deviceAuthState = GitHubDeviceAuthState()
        )
    }

    private var activeDeviceCodeResponse: GitHubDeviceCodeResponse? = null
    private var activeDevicePassphrase: String? = null
    private var activeClientId: String? = null

    fun startGitHubDeviceFlow(passphrase: String, clientId: String? = null) {
        if (passphrase.length < 6) {
            _state.value = _state.value.copy(
                syncError = "Encryption passphrase must be at least 6 characters"
            )
            return
        }

        activeDevicePassphrase = passphrase
        activeClientId = clientId

        viewModelScope.launch(ioDispatcher) {
            _state.value = _state.value.copy(
                isSyncing = true,
                syncError = null,
                deviceAuthState = GitHubDeviceAuthState(isAuthorizing = true)
            )

            val codeResult = cloudSyncManager.requestGitHubDeviceCode(clientId)
            codeResult.fold(
                onSuccess = { codeResponse ->
                    activeDeviceCodeResponse = codeResponse
                    _state.value = _state.value.copy(
                        deviceAuthState = GitHubDeviceAuthState(
                            isAuthorizing = true,
                            userCode = codeResponse.userCode,
                            verificationUri = codeResponse.verificationUri,
                            isPolling = true
                        )
                    )

                    deviceAuthJob?.cancel()
                    deviceAuthJob = viewModelScope.launch(ioDispatcher) {
                        val authResult = cloudSyncManager.awaitGitHubDeviceLogin(clientId, codeResponse, passphrase)
                        authResult.fold(
                            onSuccess = { info ->
                                cachedPassphrase = passphrase
                                activeDeviceCodeResponse = null
                                activeDevicePassphrase = null
                                _state.value = _state.value.copy(
                                    isSyncing = false,
                                    isConnectDialogOpen = false,
                                    deviceAuthState = GitHubDeviceAuthState(),
                                    syncError = null,
                                    userMessage = "Connected to GitHub as @${info.username ?: "user"}! Vault synchronized.",
                                    isErrorMessage = false
                                )
                            },
                            onFailure = { error ->
                                val msg = if (error.message?.contains("Tag", ignoreCase = true) == true ||
                                    error.message?.contains("AEAD", ignoreCase = true) == true
                                ) {
                                    "Decryption failed: Incorrect passphrase for the existing vault on GitHub."
                                } else {
                                    error.message ?: "GitHub authorization failed"
                                }
                                _state.value = _state.value.copy(
                                    isSyncing = false,
                                    syncError = msg,
                                    deviceAuthState = _state.value.deviceAuthState.copy(isPolling = false, error = msg)
                                )
                            }
                        )
                    }
                },
                onFailure = { error ->
                    val msg = error.message ?: "Failed to initiate GitHub authorization"
                    _state.value = _state.value.copy(
                        isSyncing = false,
                        syncError = msg,
                        deviceAuthState = GitHubDeviceAuthState(error = msg)
                    )
                }
            )
        }
    }

    fun checkGitHubDeviceAuthNow() {
        val codeResponse = activeDeviceCodeResponse ?: return
        val passphrase = activeDevicePassphrase ?: return
        val clientId = activeClientId

        viewModelScope.launch(ioDispatcher) {
            _state.value = _state.value.copy(
                isSyncing = true,
                deviceAuthState = _state.value.deviceAuthState.copy(isPolling = true, error = null)
            )

            val pollResult = cloudSyncManager.pollGitHubDeviceOnce(clientId, codeResponse.deviceCode)
            when (pollResult) {
                is GitHubDevicePollResult.Success -> {
                    val authResult = cloudSyncManager.connectGitHub(pollResult.accessToken, passphrase)
                    authResult.fold(
                        onSuccess = { info ->
                            cachedPassphrase = passphrase
                            activeDeviceCodeResponse = null
                            activeDevicePassphrase = null
                            deviceAuthJob?.cancel()
                            deviceAuthJob = null
                            _state.value = _state.value.copy(
                                isSyncing = false,
                                isConnectDialogOpen = false,
                                deviceAuthState = GitHubDeviceAuthState(),
                                syncError = null,
                                userMessage = "Connected to GitHub as @${info.username ?: "user"}! Vault synchronized.",
                                isErrorMessage = false
                            )
                        },
                        onFailure = { error ->
                            val msg = if (error.message?.contains("Tag", ignoreCase = true) == true ||
                                error.message?.contains("AEAD", ignoreCase = true) == true
                            ) {
                                "Decryption failed: Incorrect passphrase for the existing vault on GitHub."
                            } else {
                                error.message ?: "Failed to connect to GitHub"
                            }
                            _state.value = _state.value.copy(
                                isSyncing = false,
                                syncError = msg,
                                deviceAuthState = _state.value.deviceAuthState.copy(isPolling = false, error = msg)
                            )
                        }
                    )
                }
                is GitHubDevicePollResult.Pending -> {
                    _state.value = _state.value.copy(
                        isSyncing = false,
                        deviceAuthState = _state.value.deviceAuthState.copy(
                            isPolling = true,
                            error = "Authorization pending on GitHub. Make sure you tapped 'Authorize Koda Dev' in your browser."
                        )
                    )
                }
                is GitHubDevicePollResult.SlowDown -> {
                    _state.value = _state.value.copy(
                        isSyncing = false,
                        deviceAuthState = _state.value.deviceAuthState.copy(isPolling = true)
                    )
                }
                is GitHubDevicePollResult.Error -> {
                    _state.value = _state.value.copy(
                        isSyncing = false,
                        syncError = pollResult.message,
                        deviceAuthState = _state.value.deviceAuthState.copy(isPolling = false, error = pollResult.message)
                    )
                }
            }
        }
    }

    fun cancelGitHubDeviceFlow() {
        deviceAuthJob?.cancel()
        deviceAuthJob = null
        activeDeviceCodeResponse = null
        activeDevicePassphrase = null
        _state.value = _state.value.copy(
            isSyncing = false,
            deviceAuthState = GitHubDeviceAuthState()
        )
    }

    fun connectSync(token: String, passphrase: String) {
        if (token.isBlank()) {
            _state.value = _state.value.copy(syncError = "GitHub Personal Access Token is required")
            return
        }
        if (passphrase.length < 6) {
            _state.value = _state.value.copy(syncError = "Encryption passphrase must be at least 6 characters")
            return
        }

        viewModelScope.launch(ioDispatcher) {
            _state.value = _state.value.copy(isSyncing = true, syncError = null)
            val result = cloudSyncManager.connectGitHub(token.trim(), passphrase)
            result.fold(
                onSuccess = { info ->
                    cachedPassphrase = passphrase
                    _state.value = _state.value.copy(
                        isSyncing = false,
                        isConnectDialogOpen = false,
                        syncError = null,
                        userMessage = "Connected to GitHub as @${info.username ?: "user"}! Vault synchronized.",
                        isErrorMessage = false
                    )
                },
                onFailure = { error ->
                    val msg = if (error.message?.contains("Tag", ignoreCase = true) == true ||
                        error.message?.contains("AEAD", ignoreCase = true) == true
                    ) {
                        "Decryption failed: Incorrect passphrase for the existing vault on GitHub."
                    } else {
                        error.message ?: "Failed to connect to GitHub"
                    }
                    _state.value = _state.value.copy(
                        isSyncing = false,
                        syncError = msg
                    )
                }
            )
        }
    }

    fun disconnectSync() {
        viewModelScope.launch(ioDispatcher) {
            cloudSyncManager.logout()
            cachedPassphrase = null
            _state.value = _state.value.copy(
                userMessage = "GitHub Sync disconnected.",
                isErrorMessage = false
            )
        }
    }

    fun triggerCloudSync(passphrase: String? = null) {
        val finalPass = passphrase ?: cachedPassphrase
        if (finalPass.isNullOrBlank()) {
            _state.value = _state.value.copy(
                isPassphrasePromptOpen = true,
                pendingSyncAction = SyncAction.SYNC
            )
            return
        }

        viewModelScope.launch(ioDispatcher) {
            _state.value = _state.value.copy(isSyncing = true, isPassphrasePromptOpen = false)
            val result = cloudSyncManager.syncToGitHub(finalPass)
            result.fold(
                onSuccess = {
                    cachedPassphrase = finalPass
                    _state.value = _state.value.copy(
                        isSyncing = false,
                        userMessage = "Vault encrypted and synced to GitHub Gist!",
                        isErrorMessage = false
                    )
                },
                onFailure = { error ->
                    _state.value = _state.value.copy(
                        isSyncing = false,
                        userMessage = "Sync failed: ${error.message}",
                        isErrorMessage = true
                    )
                }
            )
        }
    }

    fun triggerCloudRestore(passphrase: String? = null) {
        val finalPass = passphrase ?: cachedPassphrase
        if (finalPass.isNullOrBlank()) {
            _state.value = _state.value.copy(
                isPassphrasePromptOpen = true,
                pendingSyncAction = SyncAction.RESTORE
            )
            return
        }

        viewModelScope.launch(ioDispatcher) {
            _state.value = _state.value.copy(isSyncing = true, isPassphrasePromptOpen = false)
            val result = cloudSyncManager.restoreFromGitHub(finalPass)
            result.fold(
                onSuccess = { count ->
                    cachedPassphrase = finalPass
                    syncGitEnvironmentInternal()
                    _state.value = _state.value.copy(
                        isSyncing = false,
                        userMessage = "Restored $count provider configuration(s) from GitHub Gist!",
                        isErrorMessage = false
                    )
                },
                onFailure = { error ->
                    val msg = if (error.message?.contains("Tag", ignoreCase = true) == true ||
                        error.message?.contains("AEAD", ignoreCase = true) == true
                    ) {
                        "Decryption failed: Incorrect passphrase"
                    } else {
                        error.message ?: "Failed to restore from GitHub"
                    }
                    _state.value = _state.value.copy(
                        isSyncing = false,
                        userMessage = "Restore failed: $msg",
                        isErrorMessage = true
                    )
                }
            )
        }
    }

    fun closePassphrasePrompt() {
        _state.value = _state.value.copy(
            isPassphrasePromptOpen = false,
            pendingSyncAction = null
        )
    }

    fun submitPassphrasePrompt(passphrase: String) {
        val action = _state.value.pendingSyncAction ?: return
        if (action == SyncAction.SYNC) {
            triggerCloudSync(passphrase)
        } else {
            triggerCloudRestore(passphrase)
        }
    }

    fun openBackupDialog() {
        _state.value = _state.value.copy(
            isBackupDialogOpen = true,
            backupExportText = null,
            syncError = null
        )
    }

    fun closeBackupDialog() {
        _state.value = _state.value.copy(
            isBackupDialogOpen = false,
            backupExportText = null,
            syncError = null
        )
    }

    fun exportEncryptedBackup(passphrase: String) {
        if (passphrase.length < 6) {
            _state.value = _state.value.copy(syncError = "Passphrase must be at least 6 characters")
            return
        }
        viewModelScope.launch(ioDispatcher) {
            try {
                val jsonText = cloudSyncManager.exportEncryptedPayloadJson(passphrase)
                _state.value = _state.value.copy(
                    backupExportText = jsonText,
                    syncError = null
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(syncError = "Export failed: ${e.message}")
            }
        }
    }

    fun importEncryptedBackup(payloadJson: String, passphrase: String) {
        if (payloadJson.isBlank()) {
            _state.value = _state.value.copy(syncError = "Backup JSON is required")
            return
        }
        if (passphrase.isBlank()) {
            _state.value = _state.value.copy(syncError = "Passphrase is required")
            return
        }
        viewModelScope.launch(ioDispatcher) {
            val result = cloudSyncManager.importEncryptedPayloadJson(payloadJson.trim(), passphrase)
            result.fold(
                onSuccess = { count ->
                    syncGitEnvironmentInternal()
                    _state.value = _state.value.copy(
                        isBackupDialogOpen = false,
                        backupExportText = null,
                        syncError = null,
                        userMessage = "Successfully imported and decrypted $count provider(s)!",
                        isErrorMessage = false
                    )
                },
                onFailure = { error ->
                    val msg = if (error.message?.contains("Tag", ignoreCase = true) == true ||
                        error.message?.contains("AEAD", ignoreCase = true) == true
                    ) {
                        "Decryption failed: Incorrect passphrase"
                    } else {
                        error.message ?: "Failed to import backup"
                    }
                    _state.value = _state.value.copy(syncError = msg)
                }
            )
        }
    }

    private fun observeGitState() {
        val repo = gitConfigRepository
        if (repo != null) {
            viewModelScope.launch {
                repo.globalConfigFlow.collect { cfg ->
                    _state.update { it.copy(git = it.git.copy(globalConfig = cfg)) }
                }
            }
            viewModelScope.launch {
                repo.credentialsFlow.collect { creds ->
                    _state.update { it.copy(git = it.git.copy(credentials = creds)) }
                }
            }
            viewModelScope.launch {
                repo.sshKeyInfoFlow.collect { sshInfo ->
                    _state.update { it.copy(git = it.git.copy(sshKeyInfo = sshInfo)) }
                }
            }
        }

        val env = gitEnvironmentManager
        if (env != null) {
            viewModelScope.launch {
                val sshReady = withContext(ioDispatcher) {
                    runCatching { env.isSshClientAvailable() }.getOrDefault(true)
                }
                _state.update { it.copy(git = it.git.copy(isSshClientInstalled = sshReady)) }
            }
        }

        val dao = projectDao
        if (dao != null) {
            viewModelScope.launch {
                dao.getAll().collect { entities ->
                    val options = entities.map { entity ->
                        GitProjectOption(
                            id = entity.id,
                            name = entity.name,
                            path = resolveProjectDirectory(entity.treeUri).absolutePath
                        )
                    }
                    val currentSelectedId = _state.value.git.selectedProjectId
                    val nextSelectedId = when {
                        currentSelectedId != null && options.any { it.id == currentSelectedId } -> currentSelectedId
                        else -> options.firstOrNull()?.id
                    }
                    val inspected = runCatching {
                        withContext(ioDispatcher) {
                            val env = gitEnvironmentManager
                            val option = nextSelectedId?.let { id -> options.firstOrNull { it.id == id } }
                            if (env != null && option != null) {
                                env.inspectRepository(
                                    projectId = option.id,
                                    projectName = option.name,
                                    projectDir = File(option.path)
                                )
                            } else {
                                null
                            }
                        }
                    }.getOrNull()
                    _state.update {
                        it.copy(
                            git = it.git.copy(
                                projects = options,
                                selectedProjectId = nextSelectedId,
                                selectedRepoStatus = inspected
                            )
                        )
                    }
                }
            }
        }
    }

    fun saveGitGlobalConfig(
        userName: String,
        userEmail: String,
        defaultBranch: String,
        pullRebase: Boolean
    ) {
        val repo = gitConfigRepository ?: return
        launchGitAction("Failed to save global Git config") {
            val sanitized = GitGlobalConfig(
                userName = userName.trim(),
                userEmail = userEmail.trim(),
                defaultBranch = defaultBranch.trim().ifBlank { "main" },
                pullRebase = pullRebase
            )
            repo.saveGlobalConfig(sanitized)
            syncGitEnvironmentInternal()
            "Saved global Git config & synced terminals" to false
        }
    }

    fun fillGitIdentityFromCloudSync() {
        val account = _state.value.syncAccount
        if (!account.isConnected) return
        val current = _state.value.git.globalConfig
        val nextName = account.username?.takeIf { it.isNotBlank() } ?: current.userName
        val nextEmail = account.email?.takeIf { it.isNotBlank() } ?: current.userEmail
        if (nextName.isBlank() && nextEmail.isBlank()) {
            _state.update {
                it.copy(
                    userMessage = "Cloud Sync account has no username or email set",
                    isErrorMessage = true
                )
            }
            return
        }
        saveGitGlobalConfig(
            userName = nextName,
            userEmail = nextEmail,
            defaultBranch = current.defaultBranch,
            pullRebase = current.pullRebase
        )
    }

    fun saveGitHostCredential(host: String, username: String, token: String) {
        val repo = gitConfigRepository ?: return
        val cleanHost = DefaultGitConfigPreferencesRepository.normalizeHost(host)
        val cleanUser = username.trim()
        val cleanToken = token.trim()
        if (cleanHost.isBlank() || cleanUser.isBlank() || cleanToken.isBlank()) {
            _state.update {
                it.copy(
                    userMessage = "Host, username, and token are all required",
                    isErrorMessage = true
                )
            }
            return
        }
        launchGitAction("Failed to save HTTPS credentials") {
            repo.saveHostCredential(cleanHost, cleanUser, cleanToken)
            syncGitEnvironmentInternal()
            "Saved HTTPS credentials for $cleanHost" to false
        }
    }

    fun removeGitHostCredential(host: String) {
        val repo = gitConfigRepository ?: return
        launchGitAction("Failed to remove HTTPS credentials") {
            repo.removeHostCredential(host)
            syncGitEnvironmentInternal()
            "Removed credentials for $host" to false
        }
    }

    fun generateSshKeyPair() {
        val repo = gitConfigRepository ?: return
        launchGitAction("Failed to generate SSH keypair") {
            val global = repo.getGlobalConfig()
            val comment = global.userEmail.ifBlank { global.userName }.ifBlank { "koda-dev@android" }
            val generated = SshKeyGenerator.generateKeyPair(comment = comment)
            repo.saveSshKeyPair(generated.info, generated.privateKeyPem)
            syncGitEnvironmentInternal()
            "Generated ${generated.info.algorithm} SSH keypair" to false
        }
    }

    fun removeSshKeyPair() {
        val repo = gitConfigRepository ?: return
        launchGitAction("Failed to remove SSH keypair") {
            repo.removeSshKeyPair()
            syncGitEnvironmentInternal()
            "Removed SSH keypair" to false
        }
    }

    fun installSshClient() {
        val env = gitEnvironmentManager ?: return
        if (_state.value.git.isBusy) return
        viewModelScope.launch(ioDispatcher) {
            _state.update {
                it.copy(
                    git = it.git.copy(
                        isBusy = true,
                        isInstallingSshClient = true,
                        sshInstallStatus = "Installing openssh-client..."
                    )
                )
            }
            val result = runCatching {
                env.installSshClient { line ->
                    val cleaned = line.trim()
                    if (cleaned.isNotEmpty()) {
                        _state.update {
                            it.copy(git = it.git.copy(sshInstallStatus = cleaned.take(120)))
                        }
                    }
                }
            }.getOrElse { Result.failure(it) }

            val sshReady = runCatching { env.isSshClientAvailable() }.getOrDefault(_state.value.git.isSshClientInstalled)
            val msg = result.getOrElse { it.message ?: "Failed to install OpenSSH client" }
            _state.update {
                it.copy(
                    git = it.git.copy(
                        isBusy = false,
                        isInstallingSshClient = false,
                        sshInstallStatus = null,
                        isSshClientInstalled = sshReady
                    ),
                    userMessage = msg,
                    isErrorMessage = result.isFailure
                )
            }
        }
    }

    fun selectGitProject(projectId: String) {
        _state.update { it.copy(git = it.git.copy(selectedProjectId = projectId)) }
        viewModelScope.launch(ioDispatcher) {
            runCatching { inspectProjectInternal(projectId, _state.value.git.projects) }
        }
    }

    fun refreshSelectedRepoStatus() {
        viewModelScope.launch(ioDispatcher) {
            runCatching {
                inspectProjectInternal(_state.value.git.selectedProjectId, _state.value.git.projects)
            }
        }
    }

    fun initSelectedProjectGit() {
        val env = gitEnvironmentManager ?: return
        val option = selectedGitProjectOption() ?: return
        launchGitAction("Failed to initialize Git repository") {
            val defaultBranch = _state.value.git.globalConfig.defaultBranch.ifBlank { "main" }
            val result = env.initRepository(File(option.path), defaultBranch)
            inspectProjectInternal(option.id, _state.value.git.projects)
            val msg = result.getOrElse { it.message ?: "Failed to initialize Git repository" }
            msg to result.isFailure
        }
    }

    fun saveSelectedProjectOrigin(originUrl: String) {
        val env = gitEnvironmentManager ?: return
        val option = selectedGitProjectOption() ?: return
        launchGitAction("Failed to update origin remote") {
            val result = env.setOriginRemote(File(option.path), originUrl.trim())
            inspectProjectInternal(option.id, _state.value.git.projects)
            val msg = result.getOrElse { it.message ?: "Failed to update origin remote" }
            msg to result.isFailure
        }
    }

    fun saveSelectedProjectLocalIdentity(name: String, email: String) {
        val env = gitEnvironmentManager ?: return
        val option = selectedGitProjectOption() ?: return
        launchGitAction("Failed to update repo identity") {
            val result = env.setLocalIdentity(File(option.path), name.trim(), email.trim())
            inspectProjectInternal(option.id, _state.value.git.projects)
            val msg = result.getOrElse { it.message ?: "Failed to update repo identity" }
            msg to result.isFailure
        }
    }

    private fun launchGitAction(
        defaultErrorMessage: String,
        action: suspend () -> Pair<String, Boolean>
    ) {
        viewModelScope.launch(ioDispatcher) {
            _state.update { it.copy(git = it.git.copy(isBusy = true)) }
            val outcome = runCatching { action() }
            outcome.fold(
                onSuccess = { (message, isError) ->
                    _state.update {
                        it.copy(
                            git = it.git.copy(isBusy = false),
                            userMessage = message,
                            isErrorMessage = isError
                        )
                    }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            git = it.git.copy(isBusy = false),
                            userMessage = error.message ?: defaultErrorMessage,
                            isErrorMessage = true
                        )
                    }
                }
            )
        }
    }

    private fun selectedGitProjectOption(): GitProjectOption? {
        val selectedId = _state.value.git.selectedProjectId ?: return null
        return _state.value.git.projects.firstOrNull { it.id == selectedId }
    }

    private fun inspectProjectInternal(projectId: String?, options: List<GitProjectOption>) {
        val env = gitEnvironmentManager ?: return
        val option = projectId?.let { id -> options.firstOrNull { it.id == id } }
        val status = option?.let {
            env.inspectRepository(projectId = it.id, projectName = it.name, projectDir = File(it.path))
        }
        val sshReady = runCatching { env.isSshClientAvailable() }.getOrDefault(true)
        _state.update {
            it.copy(
                git = it.git.copy(
                    selectedRepoStatus = status,
                    isSshClientInstalled = sshReady
                )
            )
        }
    }

    private fun syncGitEnvironmentInternal() {
        val repo = gitConfigRepository ?: return
        val env = gitEnvironmentManager ?: return
        env.syncGlobalEnvironment(
            config = repo.getGlobalConfig(),
            credentials = repo.getAllCredentialEntries(),
            sshKeyInfo = repo.getSshKeyInfo(),
            sshPrivateKeyPem = repo.getSshPrivateKey()
        )
    }

    private fun resolveProjectDirectory(rootUri: String): File {
        val trimmed = rootUri.trim()
        if (trimmed.startsWith("/")) return File(trimmed)
        val parsed = try {
            android.net.Uri.parse(trimmed)
        } catch (_: RuntimeException) {
            null
        }
        val parsedPath = try {
            parsed?.path
        } catch (_: RuntimeException) {
            null
        }
        if (parsed != null && !parsedPath.isNullOrBlank()) {
            return FileProjectFileSystem.uriToFile(parsed)
        }
        return File(trimmed.removePrefix("file://"))
    }

    fun refreshGlobalSkills() {
        skillDelegate?.refreshInstalled()
    }

    fun updateGlobalSkillSearchQuery(query: String) {
        skillDelegate?.updateSearchQuery(query)
    }

    fun searchGlobalSkillRepos() {
        skillDelegate?.searchGitHubRepos()
    }

    fun openGlobalSkillSearchRepo(repo: GitHubRepoSearchResult) {
        skillDelegate?.openSearchRepo(repo)
    }

    fun updateGlobalSkillSourceInput(input: String) {
        skillDelegate?.updateSourceInput(input)
    }

    fun discoverGlobalSkillsFromSource() {
        skillDelegate?.discoverFromSource()
    }

    fun selectCuratedGlobalSkill(entry: CuratedSkillEntry) {
        skillDelegate?.selectCuratedSkill(entry)
    }

    fun toggleGlobalSkillCandidate(slug: String) {
        skillDelegate?.toggleCandidateSelection(slug)
    }

    fun installSelectedGlobalSkills() {
        skillDelegate?.installSelectedCandidates()
    }

    fun clearDiscoveredGlobalSkills() {
        skillDelegate?.clearDiscovered()
    }

    fun toggleInstalledGlobalSkill(slug: String, enabled: Boolean) {
        skillDelegate?.toggleInstalledSkill(slug, enabled)
    }

    fun updateInstalledGlobalSkill(skill: InstalledSkill) {
        skillDelegate?.updateInstalledSkill(skill)
    }

    fun removeInstalledGlobalSkill(slug: String) {
        skillDelegate?.removeInstalledSkill(slug)
    }

    fun readGlobalSkillPreview(skill: InstalledSkill): String? {
        return skillDiscovery?.resolveSkillFile(null, skill.slug)?.content
    }

    fun selectSttEngine(engine: SttEngine) {
        sttPreferencesRepository?.setEngine(engine)
        _state.update { it.copy(sttEngine = engine) }
    }

    fun refreshMoonshineStatus() {
        val mgr = moonshineModelManager ?: return
        viewModelScope.launch(ioDispatcher) {
            mgr.refreshStatus()
        }
    }

    fun downloadMoonshineModel() {
        moonshineModelManager?.startDownload()
    }

    fun cancelMoonshineDownload() {
        moonshineModelManager?.cancelDownload()
    }

    fun deleteMoonshineModel() {
        val mgr = moonshineModelManager ?: return
        viewModelScope.launch(ioDispatcher) {
            mgr.deleteModel()
            if (_state.value.sttEngine == SttEngine.MOONSHINE_TINY) {
                selectSttEngine(SttEngine.SYSTEM)
            }
        }
    }
}
