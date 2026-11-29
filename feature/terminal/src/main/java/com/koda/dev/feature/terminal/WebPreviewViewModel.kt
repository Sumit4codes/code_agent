package com.koda.dev.feature.terminal

import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.koda.dev.core.files.FileProjectFileSystem
import com.koda.dev.core.terminal.DevServerUrlDetector
import com.koda.dev.core.terminal.StaticPreviewManager
import com.koda.dev.core.terminal.StaticPreviewState
import com.koda.dev.core.terminal.TaskManager
import com.koda.dev.core.terminal.browser.BrowserSandboxMode
import com.koda.dev.core.terminal.browser.BrowserSessionState
import com.koda.dev.core.terminal.browser.BrowserUserAgentMode
import com.koda.dev.core.terminal.browser.SandboxedWebViewBrowser
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

/**
 * A selectable local server endpoint shown in the in-app Web Preview switcher.
 */
data class PreviewServerTarget(
    val id: String,
    val label: String,
    val url: String,
    val isStatic: Boolean,
    val taskId: String? = null
)

@HiltViewModel
class WebPreviewViewModel @Inject constructor(
    private val taskManager: TaskManager,
    private val staticPreviewManager: StaticPreviewManager,
    private val browser: SandboxedWebViewBrowser
) : ViewModel() {

    val staticPreviewState: StateFlow<StaticPreviewState?> = staticPreviewManager.state
    val browserState: StateFlow<BrowserSessionState> = browser.state

    val availableTargets: StateFlow<List<PreviewServerTarget>> = combine(
        taskManager.activeTasksFlow,
        staticPreviewManager.state
    ) { tasks, staticState ->
        val targets = mutableListOf<PreviewServerTarget>()
        for (task in tasks) {
            for ((index, url) in task.detectedUrls.withIndex()) {
                val portLabel = DevServerUrlDetector.formatPortLabel(url)
                val suffix = if (index > 0) " #${index + 1}" else ""
                targets.add(
                    PreviewServerTarget(
                        id = "${task.taskId}_$index",
                        label = "${task.taskId} $portLabel$suffix",
                        url = url,
                        isStatic = false,
                        taskId = task.taskId
                    )
                )
            }
        }
        if (staticState != null) {
            targets.add(
                PreviewServerTarget(
                    id = "static_${staticState.port}",
                    label = "Static :${staticState.port}",
                    url = staticState.entryUrl,
                    isStatic = true
                )
            )
        }
        targets
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    fun attachWebView(host: ViewGroup): WebView = browser.attachToHost(host)

    fun detachWebView(host: ViewGroup) = browser.detachFromHost(host)

    fun setViewportSizePx(widthPx: Int, heightPx: Int) = browser.setViewportSizePx(widthPx, heightPx)

    fun navigate(url: String) {
        viewModelScope.launch {
            browser.navigate(url, fromAgent = false)
        }
    }

    fun goBack() {
        viewModelScope.launch { browser.goBack() }
    }

    fun goForward() {
        viewModelScope.launch { browser.goForward() }
    }

    fun reload() {
        viewModelScope.launch { browser.reload() }
    }

    fun setSandboxMode(mode: BrowserSandboxMode) = browser.setSandboxMode(mode)

    fun setUserAgentMode(mode: BrowserUserAgentMode) = browser.setUserAgentMode(mode)

    fun clearConsoleLogs() = browser.clearConsoleLogs()

    fun clearErrorBanner() = browser.clearErrorBanner()

    fun resetSandbox() {
        viewModelScope.launch { browser.resetSandbox() }
    }

    fun ensureStaticPreview(
        projectId: String,
        entryRelativePath: String? = null,
        spaFallback: Boolean = false
    ): String? {
        if (projectId.isBlank()) return null
        val rootDir = resolveProjectDirectory(projectId) ?: return null
        return staticPreviewManager.start(
            projectId = projectId,
            rootDir = rootDir,
            entryRelativePath = entryRelativePath,
            spaFallback = spaFallback
        ).entryUrl
    }

    fun setSpaFallback(enabled: Boolean) {
        staticPreviewManager.setSpaFallback(enabled)
    }

    fun stopTarget(target: PreviewServerTarget) {
        if (target.isStatic) {
            staticPreviewManager.stop()
        } else {
            target.taskId?.let { taskManager.kill(it) }
        }
    }

    private fun resolveProjectDirectory(projectId: String): File? {
        val candidate = try {
            val parsed = Uri.parse(projectId)
            if (parsed.scheme != null) {
                FileProjectFileSystem.uriToFile(parsed)
            } else {
                File(projectId)
            }
        } catch (_: Exception) {
            File(projectId)
        }
        return if (candidate.exists() && candidate.isDirectory) candidate else null
    }
}
