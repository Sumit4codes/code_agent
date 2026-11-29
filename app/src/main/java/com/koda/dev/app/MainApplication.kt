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
    lateinit var gitConfigRepository: GitConfigPreferencesRepository

    @Inject
    lateinit var gitEnvironmentManager: GitEnvironmentManager

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            runCatching {
                gitEnvironmentManager.syncGlobalEnvironment(
                    config = gitConfigRepository.getGlobalConfig(),
                    credentials = gitConfigRepository.getAllCredentialEntries(),
                    sshKeyInfo = gitConfigRepository.getSshKeyInfo(),
                    sshPrivateKeyPem = gitConfigRepository.getSshPrivateKey()
                )
            }
        }
    }
}
