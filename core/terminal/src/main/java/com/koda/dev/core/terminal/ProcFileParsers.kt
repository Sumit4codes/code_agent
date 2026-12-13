package com.koda.dev.core.terminal

import com.koda.dev.core.model.LmkRisk
import java.util.Locale

/**
 * Pure parsers for Linux /proc files and the composite LMK-risk calculation.
 * Kept Android-free so they are unit-testable on the JVM
 * (see docs/RESOURCE_MONITORING_PLAN.md).
 */
object ProcFileParsers {

    /** Parses /proc/meminfo content into a name → bytes map (values are kB in procfs). */
    fun parseMemInfo(text: String): Map<String, Long> {
        val result = mutableMapOf<String, Long>()
        for (line in text.lineSequence()) {
            val parts = line.split(':', limit = 2)
            if (parts.size != 2) continue
            val name = parts[0].trim()
            val valuePart = parts[1].trim().split(' ').firstOrNull() ?: continue
            val kb = valuePart.toLongOrNull() ?: continue
            result[name] = kb * 1024L
        }
        return result
    }

    data class CpuTimes(val total: Long, val idle: Long)

    /** Parses the aggregate `cpu` line from /proc/stat. */
    fun parseProcStatCpu(text: String): CpuTimes? {
        val line = text.lineSequence().firstOrNull { it.startsWith("cpu ") } ?: return null
        val fields = line.trim().split(Regex("""\s+"""))
        // cpu user nice system idle iowait irq softirq steal guest guest_nice
        if (fields.size < 5) return null
        val values = fields.drop(1).mapNotNull { it.toLongOrNull() }
        if (values.size < 4) return null
        val idleAll = values[3] + (values.getOrNull(4) ?: 0L) // idle + iowait
        return CpuTimes(total = values.sum(), idle = idleAll)
    }

    /** Busy CPU percentage between two samples, or null when not computable. */
    fun cpuPercent(previous: CpuTimes, current: CpuTimes): Float? {
        val totalDelta = current.total - previous.total
        val idleDelta = current.idle - previous.idle
        if (totalDelta <= 0 || idleDelta < 0 || idleDelta > totalDelta) return null
        return (1f - idleDelta.toFloat() / totalDelta.toFloat()) * 100f
    }

    /** First field of /proc/loadavg (1-minute load average). */
    fun parseLoadAvg(text: String): Float? =
        text.trim().split(' ').firstOrNull()?.toFloatOrNull()

    /** VmRSS from /proc/<pid>/status, converted to bytes. */
    fun parseVmRssBytes(statusText: String): Long? {
        for (line in statusText.lineSequence()) {
            if (line.startsWith("VmRSS:")) {
                val kb = line.substringAfter(':').trim().split(' ').firstOrNull()?.toLongOrNull()
                return kb?.let { it * 1024L }
            }
        }
        return null
    }

    /**
     * Rule-based LMK risk. Escalates on: system low-memory flag, free RAM below the
     * kernel threshold or absolute floors, swap saturation, and background-task RSS
     * share of total RAM. Every escalation adds an explanation string.
     */
    fun computeLmkRisk(
        freeRatio: Float,
        thresholdRatio: Float,
        swapUsedRatio: Float?,
        childrenRssBytes: Long,
        totalRamBytes: Long,
        lowMemory: Boolean
    ): Pair<LmkRisk, List<String>> {
        var risk = LmkRisk.LOW
        val factors = mutableListOf<String>()
        fun escalate(to: LmkRisk, factor: String) {
            if (to.ordinal > risk.ordinal) risk = to
            if (factor !in factors) factors += factor
        }
        fun pct(ratio: Float) = String.format(Locale.US, "%.0f%%", ratio * 100f)

        if (lowMemory) {
            escalate(LmkRisk.HIGH, "System reports low memory (lowMemory=true)")
        }
        if (thresholdRatio > 0f && freeRatio < thresholdRatio) {
            escalate(LmkRisk.HIGH, "Free RAM ${pct(freeRatio)} is below the system threshold ${pct(thresholdRatio)}")
        } else if (freeRatio < 0.12f) {
            escalate(LmkRisk.HIGH, "Free RAM only ${pct(freeRatio)}")
        } else if (freeRatio < 0.25f) {
            escalate(LmkRisk.MODERATE, "Free RAM low (${pct(freeRatio)})")
        }

        if (swapUsedRatio != null) {
            when {
                swapUsedRatio >= 0.90f -> escalate(LmkRisk.HIGH, "Swap ${pct(swapUsedRatio)} used")
                swapUsedRatio >= 0.80f -> escalate(LmkRisk.MODERATE, "Swap ${pct(swapUsedRatio)} used")
            }
        }

        if (totalRamBytes > 0 && childrenRssBytes > 0) {
            val share = childrenRssBytes.toFloat() / totalRamBytes.toFloat()
            when {
                share >= 0.60f -> escalate(LmkRisk.HIGH, "Background tasks using ${pct(share)} of RAM")
                share >= 0.40f -> escalate(LmkRisk.MODERATE, "Background tasks using ${pct(share)} of RAM")
            }
        }
        return risk to factors
    }
}
