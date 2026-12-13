package com.koda.dev.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.koda.dev.core.model.DeviceMetricsSnapshot
import com.koda.dev.core.model.LmkRisk
import com.koda.dev.core.model.formatBytes
import java.util.Locale

/** One-line monospace status for the terminal status line (compact to fit one line). */
fun deviceMetricsStatusLine(snapshot: DeviceMetricsSnapshot): String {
    val parts = mutableListOf<String>()
    snapshot.ramFreePercent?.let { parts += "RAM $it% free" }
    snapshot.swapUsedPercent?.let { if (snapshot.swapTotalBytes > 0) parts += "SWAP $it%" }
    val cpu = snapshot.cpuPercent?.let { "CPU ${"%.0f".format(it)}%" }
        ?: snapshot.appCpuPercent?.let { "APP-CPU ${"%.0f".format(it)}%" }
    if (cpu != null) parts += cpu
    if (snapshot.thermalStatus > 0) parts += "THERMAL ${snapshot.thermalLabel}"
    snapshot.storageFreeInternalBytes?.let { parts += "DISK ${formatBytes(it)} FREE" }
    parts += "LMK ${snapshot.lmkRisk.name}"
    return parts.joinToString(" · ")
}

@Composable
private fun riskColor(risk: LmkRisk) = when (risk) {
    LmkRisk.HIGH -> MaterialTheme.colorScheme.errorContainer
    LmkRisk.MODERATE -> MaterialTheme.colorScheme.tertiaryContainer
    LmkRisk.LOW -> MaterialTheme.colorScheme.surfaceContainer
}

/**
 * Device resource detail sheet (RAM/swap/storage gauges, 5-min free-RAM sparkline,
 * top processes by RSS, CPU/thermal/battery). Shared by Terminal and Chat.
 * See docs/RESOURCE_MONITORING_PLAN.md.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceHealthSheet(
    snapshot: DeviceMetricsSnapshot,
    history: List<DeviceMetricsSnapshot> = emptyList(),
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Device health",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface
            )

            // LMK risk banner
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = riskColor(snapshot.lmkRisk),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "LMK risk: ${snapshot.lmkRisk.name}",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (snapshot.riskFactors.isEmpty()) {
                        Text(
                            text = "No memory pressure detected.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        snapshot.riskFactors.forEach { factor ->
                            Text(
                                text = "• $factor",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Gauges
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val ramUsedFraction = if (snapshot.ramTotalBytes > 0) {
                    1f - snapshot.ramAvailableBytes.toFloat() / snapshot.ramTotalBytes.toFloat()
                } else {
                    0f
                }
                GaugeRow(
                    label = "RAM",
                    valueText = "${formatBytes(snapshot.ramAvailableBytes)} free of ${formatBytes(snapshot.ramTotalBytes)}" +
                        if (snapshot.lowMemory) " · low memory" else "",
                    usedFraction = ramUsedFraction
                )

                if (snapshot.swapTotalBytes > 0) {
                    val swapUsedFraction = (snapshot.swapTotalBytes - snapshot.swapFreeBytes).toFloat() /
                        snapshot.swapTotalBytes.toFloat()
                    GaugeRow(
                        label = "Swap",
                        valueText = "${formatBytes(snapshot.swapFreeBytes)} free of ${formatBytes(snapshot.swapTotalBytes)}",
                        usedFraction = swapUsedFraction
                    )
                }

                val storageFree = snapshot.storageFreeInternalBytes
                val storageTotal = snapshot.storageTotalInternalBytes
                if (storageFree != null) {
                    GaugeRow(
                        label = "Storage",
                        valueText = "${formatBytes(storageFree)} free" +
                            (storageTotal?.let { " of ${formatBytes(it)}" } ?: ""),
                        usedFraction = if (storageTotal != null && storageTotal > 0) {
                            1f - storageFree.toFloat() / storageTotal.toFloat()
                        } else {
                            0f
                        }
                    )
                }
                snapshot.storageFreeSharedBytes?.let { sharedFree ->
                    Text(
                        text = "Shared storage: ${formatBytes(sharedFree)} free",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Free-RAM sparkline (last ~5 minutes)
            val sparkValues = history.mapNotNull { it.ramFreePercent?.toFloat() }
            if (sparkValues.size >= 2) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Free RAM — last ${history.size * 2}s",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    FreeRamSparkline(
                        freePercents = sparkValues,
                        thresholdPercent = if (snapshot.ramTotalBytes > 0) {
                            (snapshot.ramThresholdBytes.toFloat() / snapshot.ramTotalBytes.toFloat() * 100f)
                        } else {
                            null
                        }
                    )
                }
            }

            // Processes
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Processes",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                snapshot.appPssBytes?.let { pss ->
                    ProcessRow(label = "This app (PSS)", detail = null, sizeText = formatBytes(pss))
                }
                if (snapshot.topProcesses.isEmpty()) {
                    Text(
                        text = "No background tasks using measurable memory.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    val maxRss = snapshot.topProcesses.maxOf { it.rssBytes }.coerceAtLeast(1L)
                    snapshot.topProcesses.forEach { entry ->
                        ProcessRow(
                            label = entry.label,
                            detail = entry.detail,
                            sizeText = formatBytes(entry.rssBytes),
                            fraction = entry.rssBytes.toFloat() / maxRss.toFloat()
                        )
                    }
                }
            }

            // System line items
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "System",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                StatLine("CPU", cpuText(snapshot))
                StatLine(
                    "Thermal",
                    buildString {
                        append(snapshot.thermalLabel)
                        snapshot.thermalHeadroom?.let { headroom ->
                            if (headroom.isFinite()) append(" (headroom ${"%.2f".format(Locale.US, headroom)})")
                        }
                    }
                )
                StatLine("Battery", batteryText(snapshot))
            }
        }
    }
}

private fun cpuText(snapshot: DeviceMetricsSnapshot): String = buildString {
    // System CPU via /proc/stat is SELinux-denied to the app UID on Android;
    // fall back to own-process CPU (labelled as such).
    snapshot.cpuPercent?.let { append("System ${"%.0f".format(it)}%") }
    if (snapshot.cpuPercent == null) {
        snapshot.appCpuPercent?.let { append("App ${"%.0f".format(it)}%") }
    }
    snapshot.loadAvg1m?.let { append(if (isNotEmpty()) " · load ${"%.1f".format(it)}" else "load ${"%.1f".format(it)}") }
    if (isEmpty()) append("unknown")
}

private fun batteryText(snapshot: DeviceMetricsSnapshot): String = buildString {
    val pct = snapshot.batteryPercent
    if (pct == null) {
        append("unknown")
    } else {
        append("$pct%")
        snapshot.batteryTempC?.let { append(" · ${"%.1f".format(it)}°C") }
        append(if (snapshot.batteryCharging == true) " · charging" else " · discharging")
    }
}

@Composable
private fun GaugeRow(
    label: String,
    valueText: String,
    usedFraction: Float
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(usedFraction.coerceIn(0f, 1f))
                    .height(10.dp)
                    .background(MaterialTheme.colorScheme.primary)
            )
        }
    }
}

@Composable
private fun ProcessRow(
    label: String,
    detail: String?,
    sizeText: String,
    fraction: Float? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.fillMaxWidth(0.72f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            if (!detail.isNullOrBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    fontFamily = FontFamily.Monospace
                )
            }
            if (fraction != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction.coerceIn(0f, 1f))
                            .height(6.dp)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }
        }
        Text(
            text = sizeText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun StatLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun FreeRamSparkline(freePercents: List<Float>, thresholdPercent: Float?) {
    val lineColor = MaterialTheme.colorScheme.primary
    val thresholdColor = MaterialTheme.colorScheme.error
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    // drawWithCache caches the Path across draws; onDrawBehind rewinds (buffer-reusing)
    // and rebuilds it from the latest data instead of allocating a new Path per frame.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(12.dp))
            .drawWithCache {
                val path = Path()
                onDrawBehind {
                    drawRect(trackColor, Offset.Zero, size)
                    val width = size.width
                    val height = size.height
                    fun yFor(percent: Float): Float =
                        height - (percent.coerceIn(0f, 100f) / 100f) * height

                    if (thresholdPercent != null && thresholdPercent in 0f..100f) {
                        val ty = yFor(thresholdPercent)
                        var x = 0f
                        while (x < width) {
                            drawLine(
                                color = thresholdColor,
                                start = Offset(x, ty),
                                end = Offset(minOf(x + 12f, width), ty),
                                strokeWidth = 2f
                            )
                            x += 20f
                        }
                    }

                    if (freePercents.size >= 2) {
                        path.rewind()
                        freePercents.forEachIndexed { index, percent ->
                            val x = width * index / (freePercents.size - 1)
                            val y = yFor(percent)
                            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        }
                        drawPath(path = path, color = lineColor, style = Stroke(width = 3f))
                    }
                }
            }
    )
}
