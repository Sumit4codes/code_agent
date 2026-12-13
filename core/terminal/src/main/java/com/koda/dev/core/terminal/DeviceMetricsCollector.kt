package com.koda.dev.core.terminal

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Process
import android.os.StatFs
import com.koda.dev.core.model.DeviceMetricsSnapshot
import com.koda.dev.core.model.ProcessMemoryEntry
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Samples device resources (RAM/swap, per-task RSS, CPU, thermal, battery, storage)
 * and derives an LMK-risk band. See docs/RESOURCE_MONITORING_PLAN.md.
 *
 * Sampling is reference-counted: the loop runs only while at least one consumer
 * (Terminal/Chat ViewModel) has called [acquire] without [release]. [snapshotNow]
 * works regardless of the loop (used by the get_device_metrics agent tool).
 */
@Singleton
class DeviceMetricsCollector @Inject constructor(
    @ApplicationContext private val context: Context,
    private val taskManager: TaskManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _latest = MutableStateFlow<DeviceMetricsSnapshot?>(null)
    val latest: StateFlow<DeviceMetricsSnapshot?> = _latest.asStateFlow()

    private val _history = MutableStateFlow<List<DeviceMetricsSnapshot>>(emptyList())
    val history: StateFlow<List<DeviceMetricsSnapshot>> = _history.asStateFlow()

    private var refCount = 0
    private var samplingJob: Job? = null
    private var previousCpu: ProcFileParsers.CpuTimes? = null
    private var previousElapsedCpuMs: Long? = null
    private var previousSampleWallMs: Long? = null

    @Synchronized
    fun acquire() {
        refCount++
        if (refCount == 1) startSampling()
    }

    @Synchronized
    fun release() {
        refCount = (refCount - 1).coerceAtLeast(0)
        if (refCount == 0) {
            samplingJob?.cancel()
            samplingJob = null
        }
    }

    private fun startSampling() {
        if (samplingJob?.isActive == true) return
        samplingJob = scope.launch {
            while (isActive) {
                runCatching { sampleAndPublish() }
                delay(SAMPLE_INTERVAL_MS)
            }
        }
    }

    private fun sampleAndPublish() {
        val snapshot = buildSnapshot()
        _latest.value = snapshot
        _history.value = (_history.value + snapshot).takeLast(HISTORY_SAMPLES)
    }

    /** One-shot snapshot (does not alter sampling history beyond CPU-delta state). */
    suspend fun snapshotNow(): DeviceMetricsSnapshot = withContext(Dispatchers.IO) {
        buildSnapshot()
    }

    private fun buildSnapshot(): DeviceMetricsSnapshot {
        val now = System.currentTimeMillis()

        // --- System RAM (framework) ---
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memInfo)
        val ramTotal = memInfo.totalMem
        val ramAvail = memInfo.availMem
        val ramThreshold = memInfo.threshold
        val lowMemory = memInfo.lowMemory

        // --- Swap + CPU + load from /proc ---
        var swapTotal = 0L
        var swapFree = 0L
        val meminfoText = readProcFile("meminfo")
        if (meminfoText != null) {
            val parsed = ProcFileParsers.parseMemInfo(meminfoText)
            swapTotal = parsed["SwapTotal"] ?: 0L
            swapFree = parsed["SwapFree"] ?: 0L
        }

        var cpuPercent: Float? = null
        val statText = readProcFile("stat")
        if (statText != null) {
            val current = ProcFileParsers.parseProcStatCpu(statText)
            val previous = previousCpu
            previousCpu = current
            if (current != null && previous != null) {
                cpuPercent = ProcFileParsers.cpuPercent(previous, current)
            }
        }
        val loadAvg = readProcFile("loadavg")?.let { ProcFileParsers.parseLoadAvg(it) }

        // Own-process CPU fallback: /proc/stat + /proc/loadavg are denied to the app
        // UID by SELinux (proc_stat/proc_loadavg labels), unlike /proc/meminfo.
        val elapsedCpuMs = runCatching { Process.getElapsedCpuTime() }.getOrNull()
        val appCpuPercent = runCatching {
            val prevElapsed = previousElapsedCpuMs
            val prevWall = previousSampleWallMs
            if (elapsedCpuMs != null && prevElapsed != null && prevWall != null) {
                val wallDelta = now - prevWall
                if (wallDelta > 0) ((elapsedCpuMs - prevElapsed).toFloat() / wallDelta.toFloat()) * 100f else null
            } else {
                null
            }
        }.getOrNull()
        if (elapsedCpuMs != null) {
            previousElapsedCpuMs = elapsedCpuMs
            previousSampleWallMs = now
        }

        // --- App PSS ---
        val appPssBytes = runCatching {
            val infos = activityManager?.getProcessMemoryInfo(intArrayOf(Process.myPid()))
            infos?.firstOrNull()?.totalPss?.let { it * 1024L }
        }.getOrNull()

        // --- Background task RSS (own children only) ---
        val topProcesses = mutableListOf<ProcessMemoryEntry>()
        var childrenRssBytes = 0L
        runCatching {
            for (task in taskManager.list()) {
                if (!task.isAlive) continue
                val pid = task.pid ?: continue
                val rss = readProcFile("$pid/status")?.let { ProcFileParsers.parseVmRssBytes(it) } ?: continue
                childrenRssBytes += rss
                topProcesses += ProcessMemoryEntry(
                    label = task.taskId,
                    rssBytes = rss,
                    taskId = task.taskId,
                    detail = task.command.take(48)
                )
            }
        }
        topProcesses.sortByDescending { it.rssBytes }

        val freeRatio = if (ramTotal > 0) ramAvail.toFloat() / ramTotal.toFloat() else 0f
        val thresholdRatio = if (ramTotal > 0) ramThreshold.toFloat() / ramTotal.toFloat() else 0f
        val swapUsedRatio = if (swapTotal > 0) (swapTotal - swapFree).toFloat() / swapTotal.toFloat() else null
        val (risk, factors) = ProcFileParsers.computeLmkRisk(
            freeRatio = freeRatio,
            thresholdRatio = thresholdRatio,
            swapUsedRatio = swapUsedRatio,
            childrenRssBytes = childrenRssBytes,
            totalRamBytes = ramTotal,
            lowMemory = lowMemory
        )

        // --- Thermal (API 29+ status, API 31+ headroom) ---
        var thermalStatus = 0
        var thermalHeadroom: Float? = null
        runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                thermalStatus = pm?.currentThermalStatus ?: 0
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                pm?.getThermalHeadroom(0)?.takeIf { it.isFinite() }?.let { thermalHeadroom = it }
            }
        }

        // --- Battery (sticky broadcast) ---
        var batteryPercent: Int? = null
        var batteryCharging: Boolean? = null
        var batteryTempC: Float? = null
        runCatching {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            if (level >= 0 && scale > 0) batteryPercent = (level * 100) / scale
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            batteryCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
            if (tempTenths != Int.MIN_VALUE) batteryTempC = tempTenths / 10f
        }

        // --- Storage ---
        val storageInternal = runCatching { StatFs(context.filesDir.absolutePath).availableBytes }.getOrNull()
        val storageInternalTotal = runCatching { StatFs(context.filesDir.absolutePath).totalBytes }.getOrNull()
        val storageShared = runCatching {
            val sdcard = File("/sdcard")
            if (sdcard.exists()) StatFs(sdcard.absolutePath).availableBytes else null
        }.getOrNull()
        val storageSharedTotal = runCatching {
            val sdcard = File("/sdcard")
            if (sdcard.exists()) StatFs(sdcard.absolutePath).totalBytes else null
        }.getOrNull()

        return DeviceMetricsSnapshot(
            timestampMs = now,
            ramTotalBytes = ramTotal,
            ramAvailableBytes = ramAvail,
            ramThresholdBytes = ramThreshold,
            lowMemory = lowMemory,
            swapTotalBytes = swapTotal,
            swapFreeBytes = swapFree,
            appPssBytes = appPssBytes,
            cpuPercent = cpuPercent,
            appCpuPercent = appCpuPercent,
            loadAvg1m = loadAvg,
            thermalStatus = thermalStatus,
            thermalHeadroom = thermalHeadroom,
            batteryPercent = batteryPercent,
            batteryCharging = batteryCharging,
            batteryTempC = batteryTempC,
            storageFreeInternalBytes = storageInternal,
            storageTotalInternalBytes = storageInternalTotal,
            storageFreeSharedBytes = storageShared,
            storageTotalSharedBytes = storageSharedTotal,
            lmkRisk = risk,
            riskFactors = factors,
            topProcesses = topProcesses.take(MAX_TOP_PROCESSES)
        )
    }

    private fun readProcFile(name: String): String? = runCatching {
        File("/proc/$name").readText()
    }.getOrNull()

    private companion object {
        const val SAMPLE_INTERVAL_MS = 2_000L
        const val HISTORY_SAMPLES = 150 // ~5 minutes at the sample interval
        const val MAX_TOP_PROCESSES = 5
    }
}
