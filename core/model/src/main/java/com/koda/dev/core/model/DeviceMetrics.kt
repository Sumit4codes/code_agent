package com.koda.dev.core.model

/** Composite low-memory-killer (LMK) pressure band derived in ProcFileParsers.computeLmkRisk. */
enum class LmkRisk { LOW, MODERATE, HIGH }

/** Memory footprint of one background task/process, for the health sheet and task rows. */
data class ProcessMemoryEntry(
    val label: String,
    val rssBytes: Long,
    val taskId: String? = null,
    val detail: String? = null
)

/**
 * Point-in-time device resource snapshot (see docs/RESOURCE_MONITORING_PLAN.md).
 * Nullable fields mean "unavailable on this API level / read failed" — UI hides them.
 */
data class DeviceMetricsSnapshot(
    val timestampMs: Long,
    val ramTotalBytes: Long,
    val ramAvailableBytes: Long,
    val ramThresholdBytes: Long,
    val lowMemory: Boolean,
    val swapTotalBytes: Long,
    val swapFreeBytes: Long,
    val appPssBytes: Long? = null,
    val cpuPercent: Float? = null,
    /** Own-process CPU% fallback when /proc/stat is denied to the app (SELinux proc_stat). */
    val appCpuPercent: Float? = null,
    val loadAvg1m: Float? = null,
    val thermalStatus: Int = 0,
    val thermalHeadroom: Float? = null,
    val batteryPercent: Int? = null,
    val batteryCharging: Boolean? = null,
    val batteryTempC: Float? = null,
    val storageFreeInternalBytes: Long? = null,
    val storageTotalInternalBytes: Long? = null,
    val storageFreeSharedBytes: Long? = null,
    val storageTotalSharedBytes: Long? = null,
    val lmkRisk: LmkRisk = LmkRisk.LOW,
    val riskFactors: List<String> = emptyList(),
    val topProcesses: List<ProcessMemoryEntry> = emptyList()
) {
    /** 0..100, or null when total RAM is unknown. */
    val ramFreePercent: Int?
        get() = if (ramTotalBytes > 0) ((ramAvailableBytes * 100) / ramTotalBytes).toInt() else null

    val swapUsedPercent: Int?
        get() = if (swapTotalBytes > 0) {
            (((swapTotalBytes - swapFreeBytes) * 100) / swapTotalBytes).toInt()
        } else {
            null
        }

    val thermalLabel: String
        get() = thermalStatusLabel(thermalStatus)

    /** Compact multi-line rendering for the agent (get_device_metrics tool / stall warnings). */
    fun formatForAgent(): String = buildString {
        append("RAM free ")
        append(ramFreePercent?.let { "$it%" } ?: "unknown")
        append(" (${formatBytes(ramAvailableBytes)} of ${formatBytes(ramTotalBytes)}")
        if (ramThresholdBytes > 0) append(", threshold ${formatBytes(ramThresholdBytes)}")
        if (lowMemory) append(", system lowMemory=true")
        append("); swap used ")
        append(swapUsedPercent?.let { "$it%" } ?: "unknown")
        append(" (${formatBytes(swapFreeBytes)} free)")
        appPssBytes?.let { append("; app PSS ${formatBytes(it)}") }
        cpuPercent?.let { append("; CPU ${"%.0f".format(it)}%") }
        appCpuPercent?.let { append("; app CPU ${"%.0f".format(it)}%") }
        loadAvg1m?.let { append("; load1m ${"%.1f".format(it)}") }
        append("; thermal $thermalLabel")
        thermalHeadroom?.let { if (it.isFinite()) append(" (headroom ${"%.2f".format(it)})") }
        batteryPercent?.let {
            append("; battery $it%")
            batteryTempC?.let { t -> append(" ${"%.1f".format(t)}°C") }
            append(if (batteryCharging == true) " charging" else " discharging")
        }
        storageFreeInternalBytes?.let { append("; internal storage free ${formatBytes(it)}") }
        storageFreeSharedBytes?.let { append("; shared storage free ${formatBytes(it)}") }
        append("; LMK risk $lmkRisk")
        if (riskFactors.isNotEmpty()) append(" [${riskFactors.joinToString("; ")}]")
        if (topProcesses.isNotEmpty()) {
            append("; top processes: ")
            append(topProcesses.joinToString(", ") { entry ->
                buildString {
                    append(entry.label)
                    entry.taskId?.let { append(" ($it)") }
                    append(" ${formatBytes(entry.rssBytes)}")
                }
            })
        }
    }
}

/** PowerManager thermal status (0..6) → user/agent-readable label. Unknown values pass through. */
fun thermalStatusLabel(status: Int): String = when (status) {
    0 -> "NONE"
    1 -> "LIGHT"
    2 -> "MODERATE"
    3 -> "SEVERE"
    4 -> "CRITICAL"
    5 -> "EMERGENCY"
    6 -> "FATAL"
    else -> "UNKNOWN($status)"
}

/** Human-readable byte size (binary units, 1 decimal under 10 of unit). */
fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "unknown"
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unitIndex = 0
    while (value >= 1024 && unitIndex < units.lastIndex) {
        value /= 1024
        unitIndex++
    }
    return if (unitIndex == 0) {
        "${bytes} B"
    } else {
        (if (value >= 10) "%.0f" else "%.1f").format(value) + " " + units[unitIndex]
    }
}
