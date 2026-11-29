package com.koda.dev.app

import android.app.Application
import com.koda.dev.core.data.GitConfigPreferencesRepository
import com.koda.dev.core.terminal.GitEnvironmentManager
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class MainApplication : Application() {

    @Inject
    lateinit var gitConfigRepository: dagger.Lazy<GitConfigPreferencesRepository>

    @Inject
    lateinit var gitEnvironmentManager: dagger.Lazy<GitEnvironmentManager>

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            runCatching {
                val repo = gitConfigRepository.get()
                gitEnvironmentManager.get().syncGlobalEnvironment(
                    config = repo.getGlobalConfig(),
                    credentials = repo.getAllCredentialEntries(),
                    sshKeyInfo = repo.getSshKeyInfo(),
                    sshPrivateKeyPem = repo.getSshPrivateKey()
                )
            }
        }
    }
}
