package com.koda.dev.core.ai.stt

import ai.moonshine.voice.AssetDownloader
import ai.moonshine.voice.JNI
import ai.moonshine.voice.ModelCache
import ai.moonshine.voice.ModelSpec
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages the optional, on-demand download and storage of the Moonshine Tiny Streaming model
 * in `noBackupFilesDir/moonshine-models`.
 */
@Singleton
class MoonshineModelManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null

    private val _downloadState = MutableStateFlow<MoonshineDownloadState>(MoonshineDownloadState.NotDownloaded)
    val downloadState: StateFlow<MoonshineDownloadState> = _downloadState.asStateFlow()

    val modelSpec: ModelSpec by lazy {
        ModelSpec.stt(LANGUAGE_EN, JNI.MOONSHINE_MODEL_ARCH_TINY_STREAMING, false)
    }

    fun modelDirectory(): File = ModelCache.directoryFor(context, modelSpec, null)

    fun refreshStatus(): MoonshineDownloadState {
        if (downloadJob?.isActive == true) return _downloadState.value
        val dir = modelDirectory()
        val present = runCatching { AssetDownloader(okHttpClient).isModelPresent(dir, modelSpec) }
            .getOrDefault(false)
        val next = if (present) {
            MoonshineDownloadState.Downloaded(computeDirSizeBytes(dir))
        } else {
            MoonshineDownloadState.NotDownloaded
        }
        _downloadState.value = next
        return next
    }

    fun isDownloaded(): Boolean {
        val dir = modelDirectory()
        return runCatching { AssetDownloader(okHttpClient).isModelPresent(dir, modelSpec) }
            .getOrDefault(false)
    }

    fun startDownload() {
        if (downloadJob?.isActive == true) return
        _downloadState.value = MoonshineDownloadState.Downloading(progress = 0f, currentFile = "Preparing...")
        downloadJob = scope.launch {
            try {
                val dir = modelDirectory()
                val downloader = AssetDownloader(okHttpClient)
                downloader.ensureModelPresent(dir, modelSpec) { relativePath, fileIndex, totalFiles, bytesDownloaded, bytesTotal ->
                    val fileFraction = if (bytesTotal > 0L) {
                        (bytesDownloaded.toFloat() / bytesTotal.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    val overall = if (totalFiles > 0) {
                        (((fileIndex - 1) + fileFraction) / totalFiles.toFloat()).coerceIn(0f, 1f)
                    } else fileFraction
                    _downloadState.value = MoonshineDownloadState.Downloading(
                        progress = overall,
                        currentFile = relativePath.substringAfterLast('/')
                    )
                }
                _downloadState.value = MoonshineDownloadState.Downloaded(computeDirSizeBytes(dir))
            } catch (e: CancellationException) {
                _downloadState.value = MoonshineDownloadState.NotDownloaded
                throw e
            } catch (e: Exception) {
                _downloadState.value = MoonshineDownloadState.Error(
                    e.message ?: "Failed to download Moonshine Tiny Streaming model."
                )
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        refreshStatus()
    }

    suspend fun deleteModel() = withContext(Dispatchers.IO) {
        downloadJob?.cancel()
        downloadJob = null
        runCatching {
            val dir = modelDirectory()
            if (dir.exists()) {
                dir.deleteRecursively()
            }
        }
        _downloadState.value = MoonshineDownloadState.NotDownloaded
    }

    companion object {
        const val LANGUAGE_EN = "en"

        internal fun computeDirSizeBytes(dir: File): Long {
            if (!dir.exists()) return 0L
            return dir.walkTopDown()
                .filter { it.isFile }
                .sumOf { it.length() }
        }
    }
}
