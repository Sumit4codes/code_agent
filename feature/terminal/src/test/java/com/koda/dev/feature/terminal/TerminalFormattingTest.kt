package com.koda.dev.feature.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalFormattingTest {

    @Test
    fun `formatTerminalDisplayPath keeps trailing folder visible on long internal paths`() {
        val formatted = formatTerminalDisplayPath("/data/user/0/com.koda.dev/files", maxChars = 16)
        assertTrue(formatted.length <= 16)
        assertTrue(formatted.contains("..."))
        assertTrue(formatted.endsWith("/files"))
    }

    @Test
    fun `formatTerminalDisplayPath abbreviates primary external storage`() {
        assertEquals(
            "~/Documents/app",
            formatTerminalDisplayPath("/storage/emulated/0/Documents/app", maxChars = 24)
        )
    }
}
