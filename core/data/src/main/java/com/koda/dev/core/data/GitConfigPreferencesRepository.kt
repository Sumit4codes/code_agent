package com.koda.dev.core.data

import android.content.Context
import android.content.SharedPreferences
import com.koda.dev.core.model.GitCredentialEntry
import com.koda.dev.core.model.GitGlobalConfig
import com.koda.dev.core.model.GitHostCredentialMeta
import com.koda.dev.core.model.GitSshKeyInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

interface GitConfigPreferencesRepository {
    val globalConfigFlow: StateFlow<GitGlobalConfig>
    val credentialsFlow: StateFlow<List<GitHostCredentialMeta>>
    val sshKeyInfoFlow: StateFlow<GitSshKeyInfo?>

    fun getGlobalConfig(): GitGlobalConfig
    fun getCredentialsMeta(): List<GitHostCredentialMeta>
    fun getAllCredentialEntries(): List<GitCredentialEntry>
    fun getHostToken(host: String): String?
    fun getSshKeyInfo(): GitSshKeyInfo?
    fun getSshPrivateKey(): String?

    suspend fun saveGlobalConfig(config: GitGlobalConfig)
    suspend fun saveHostCredential(host: String, username: String, token: String)
    suspend fun removeHostCredential(host: String)
    suspend fun saveSshKeyPair(info: GitSshKeyInfo, privateKeyPem: String)
    suspend fun removeSshKeyPair()
}

@Singleton
class DefaultGitConfigPreferencesRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val apiKeyStorage: ApiKeyStorage
) : GitConfigPreferencesRepository {

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences("git_config_preferences", Context.MODE_PRIVATE)
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _globalConfigFlow: MutableStateFlow<GitGlobalConfig> by lazy {
        MutableStateFlow(loadGlobalConfig())
    }
    override val globalConfigFlow: StateFlow<GitGlobalConfig>
        get() = _globalConfigFlow.asStateFlow()

    private val _credentialsFlow: MutableStateFlow<List<GitHostCredentialMeta>> by lazy {
        MutableStateFlow(loadCredentialsMeta())
    }
    override val credentialsFlow: StateFlow<List<GitHostCredentialMeta>>
        get() = _credentialsFlow.asStateFlow()

    private val _sshKeyInfoFlow: MutableStateFlow<GitSshKeyInfo?> by lazy {
        MutableStateFlow(loadSshKeyInfo())
    }
    override val sshKeyInfoFlow: StateFlow<GitSshKeyInfo?>
        get() = _sshKeyInfoFlow.asStateFlow()

    private fun loadGlobalConfig(): GitGlobalConfig {
        val raw = prefs.getString(KEY_GLOBAL_CONFIG, null) ?: return GitGlobalConfig()
        return runCatching { json.decodeFromString(GitGlobalConfig.serializer(), raw) }
            .getOrDefault(GitGlobalConfig())
    }

    private fun loadCredentialsMeta(): List<GitHostCredentialMeta> {
        val raw = prefs.getString(KEY_CREDENTIALS_META, null) ?: return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(GitHostCredentialMeta.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    private fun loadSshKeyInfo(): GitSshKeyInfo? {
        val raw = prefs.getString(KEY_SSH_INFO, null) ?: return null
        return runCatching { json.decodeFromString(GitSshKeyInfo.serializer(), raw) }
            .getOrNull()
            ?.takeIf { it.publicKey.isNotBlank() }
    }

    override fun getGlobalConfig(): GitGlobalConfig = _globalConfigFlow.value

    override fun getCredentialsMeta(): List<GitHostCredentialMeta> = _credentialsFlow.value

    override fun getHostToken(host: String): String? {
        val normHost = normalizeHost(host)
        if (normHost.isBlank()) return null
        return apiKeyStorage.getKey(tokenKey(normHost))
    }

    override fun getAllCredentialEntries(): List<GitCredentialEntry> {
        return _credentialsFlow.value.mapNotNull { meta ->
            val token = getHostToken(meta.host)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            GitCredentialEntry(
                host = meta.host,
                username = meta.username.ifBlank { "git" },
                token = token
            )
        }
    }

    override fun getSshKeyInfo(): GitSshKeyInfo? = _sshKeyInfoFlow.value

    override fun getSshPrivateKey(): String? {
        return apiKeyStorage.getKey(KEY_SSH_PRIVATE_STORAGE)?.takeIf { it.isNotBlank() }
    }

    override suspend fun saveGlobalConfig(config: GitGlobalConfig) {
        val sanitized = config.copy(
            userName = config.userName.trim(),
            userEmail = config.userEmail.trim(),
            defaultBranch = config.defaultBranch.trim().ifBlank { "main" }
        )
        prefs.edit()
            .putString(KEY_GLOBAL_CONFIG, json.encodeToString(GitGlobalConfig.serializer(), sanitized))
            .apply()
        _globalConfigFlow.value = sanitized
    }

    override suspend fun saveHostCredential(host: String, username: String, token: String) {
        val normHost = normalizeHost(host)
        val cleanUser = username.trim().ifBlank { "x-access-token" }
        val cleanToken = token.trim()
        require(normHost.isNotBlank()) { "Host cannot be blank" }
        require(cleanToken.isNotBlank()) { "Access token cannot be blank" }

        apiKeyStorage.storeKey(tokenKey(normHost), cleanToken)

        val updated = _credentialsFlow.value
            .filterNot { it.host.equals(normHost, ignoreCase = true) } +
            GitHostCredentialMeta(host = normHost, username = cleanUser)
        val sorted = updated.sortedBy { it.host }
        prefs.edit()
            .putString(KEY_CREDENTIALS_META, json.encodeToString(ListSerializer(GitHostCredentialMeta.serializer()), sorted))
            .apply()
        _credentialsFlow.value = sorted
    }

    override suspend fun removeHostCredential(host: String) {
        val normHost = normalizeHost(host)
        if (normHost.isBlank()) return
        apiKeyStorage.removeKey(tokenKey(normHost))

        val updated = _credentialsFlow.value.filterNot { it.host.equals(normHost, ignoreCase = true) }
        prefs.edit()
            .putString(KEY_CREDENTIALS_META, json.encodeToString(ListSerializer(GitHostCredentialMeta.serializer()), updated))
            .apply()
        _credentialsFlow.value = updated
    }

    override suspend fun saveSshKeyPair(info: GitSshKeyInfo, privateKeyPem: String) {
        val cleanPrivate = privateKeyPem.trimEnd() + "\n"
        apiKeyStorage.storeKey(KEY_SSH_PRIVATE_STORAGE, cleanPrivate)
        prefs.edit()
            .putString(KEY_SSH_INFO, json.encodeToString(GitSshKeyInfo.serializer(), info))
            .apply()
        _sshKeyInfoFlow.value = info
    }

    override suspend fun removeSshKeyPair() {
        apiKeyStorage.removeKey(KEY_SSH_PRIVATE_STORAGE)
        prefs.edit().remove(KEY_SSH_INFO).apply()
        _sshKeyInfoFlow.value = null
    }

    companion object {
        private const val KEY_GLOBAL_CONFIG = "git_global_config"
        private const val KEY_CREDENTIALS_META = "git_credentials_meta"
        private const val KEY_SSH_INFO = "git_ssh_info"
        private const val KEY_SSH_PRIVATE_STORAGE = "git_ssh_private_key"

        fun normalizeHost(rawHost: String): String {
            return rawHost.trim()
                .lowercase()
                .removePrefix("https://")
                .removePrefix("http://")
                .removePrefix("ssh://")
                .substringBefore("/")
                .substringAfterLast("@")
                .filterNot { it.isWhitespace() }
        }

        private fun tokenKey(normalizedHost: String): String = "git_pat_$normalizedHost"
    }
}
