package com.koda.dev.core.terminal

import com.koda.dev.core.model.LmkRisk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcFileParsersTest {

    @Test
    fun parseMemInfoConvertsKbToBytes() {
        val parsed = ProcFileParsers.parseMemInfo(
            """
            MemTotal:        3812345 kB
            MemFree:          500000 kB
            SwapTotal:       2621440 kB
            SwapFree:        2621440 kB
            MissingUnits:    42
            """.trimIndent()
        )
        assertEquals(3812345L * 1024, parsed["MemTotal"])
        assertEquals(2621440L * 1024, parsed["SwapTotal"])
        assertEquals(42L * 1024, parsed["MissingUnits"])
        assertEquals(5, parsed.size)
    }

    @Test
    fun parseProcStatAndCpuPercent() {
        val before = ProcFileParsers.parseProcStatCpu("cpu  100 0 100 800 0 0 0 0 0 0\ncpu0 1 1 1 1 0 0 0 0")
        val after = ProcFileParsers.parseProcStatCpu("cpu  200 0 200 1600 0 0 0 0 0 0\ncpu0 2 2 2 2 0 0 0 0")
        assertEquals(1000L, before!!.total)
        assertEquals(800L, before.idle)
        // Δtotal=1000, Δidle=800 → 20% busy.
        assertEquals(20f, ProcFileParsers.cpuPercent(before, after!!)!!, 0.01f)
    }

    @Test
    fun cpuPercentGuardsDegenerateDeltas() {
        val t = ProcFileParsers.CpuTimes(total = 100, idle = 50)
        assertNull(ProcFileParsers.cpuPercent(t, t))
        assertNull(ProcFileParsers.cpuPercent(t, ProcFileParsers.CpuTimes(total = 90, idle = 40)))
        assertNull(ProcFileParsers.parseProcStatCpu("not a stat line"))
    }

    @Test
    fun parseLoadAvgAndVmRss() {
        assertEquals(2.14f, ProcFileParsers.parseLoadAvg("2.14 1.80 1.20 3/512 1234")!!, 0.001f)
        val rss = ProcFileParsers.parseVmRssBytes("Name:\tjava\nVmRSS:\t  524288 kB\nVmSize:\t 999999 kB")
        assertEquals(524288L * 1024, rss)
        assertNull(ProcFileParsers.parseVmRssBytes("Name:\tjava\n"))
    }

    @Test
    fun lmkRiskBandsAndFactors() {
        val total = 4_000_000_000L

        // Healthy: 50% free, low swap.
        val (low, lowFactors) = ProcFileParsers.computeLmkRisk(
            freeRatio = 0.50f, thresholdRatio = 0.08f, swapUsedRatio = 0.10f,
            childrenRssBytes = 100_000_000L, totalRamBytes = total, lowMemory = false
        )
        assertEquals(LmkRisk.LOW, low)
        assertTrue(lowFactors.isEmpty())

        // Low free (under threshold) + saturated swap + heavy children → HIGH with factors.
        val (high, highFactors) = ProcFileParsers.computeLmkRisk(
            freeRatio = 0.05f, thresholdRatio = 0.08f, swapUsedRatio = 0.95f,
            childrenRssBytes = (total * 0.7).toLong(), totalRamBytes = total, lowMemory = true
        )
        assertEquals(LmkRisk.HIGH, high)
        assertTrue(highFactors.any { it.contains("low memory") })
        assertTrue(highFactors.any { it.contains("below the system threshold") })
        assertTrue(highFactors.any { it.contains("Swap 95%") })
        assertTrue(highFactors.any { it.contains("of RAM") })

        // Moderate: 20% free only.
        val (moderate, _) = ProcFileParsers.computeLmkRisk(
            freeRatio = 0.20f, thresholdRatio = 0.08f, swapUsedRatio = null,
            childrenRssBytes = 0L, totalRamBytes = total, lowMemory = false
        )
        assertEquals(LmkRisk.MODERATE, moderate)
    }
}
