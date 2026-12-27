package com.koda.dev.feature.projects

import com.koda.dev.core.common.formatRelativeTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectsFormattingTest {

    @Test
    fun `compactProjectPath abbreviates primary storage and strips file scheme`() {
        assertEquals(
            "~/Downloads/code_agent",
            compactProjectPath("file:///storage/emulated/0/Downloads/code_agent")
        )
        assertEquals(
            "~/Downloads",
            compactProjectPath("file:///storage/emulated/0/Downloads/code_agent", projectName = "code_agent")
        )
        assertEquals(
            "~/Downloads/code_agent",
            compactProjectPath("file:///storage/emulated/0/Downloads/code_agent", projectName = "Custom Name")
        )
        assertEquals(
            "~",
            compactProjectPath("file:///storage/emulated/0/")
        )
        assertEquals(
            "/work/my_repo",
            compactProjectPath("/work/my_repo/")
        )
    }

    @Test
    fun `compactProjectPath middle-ellipsizes long paths while keeping folder name`() {
        val longPath = "file:///storage/emulated/0/Workspace/client_projects/very_long_project_name"
        val compacted = compactProjectPath(longPath, maxChars = 34)
        assertTrue(compacted.length <= 34)
        assertTrue(compacted.startsWith("~/"))
        assertTrue(compacted.contains("..."))
        assertTrue(compacted.endsWith("project_name"))
    }

    @Test
    fun `formatRelativeTime formats non-positive and elapsed units`() {
        val now = 10_000_000_000L
        assertEquals("", formatRelativeTime(0L, now))
        assertEquals("Just now", formatRelativeTime(now - 20_000L, now))
        assertEquals("5m ago", formatRelativeTime(now - 5 * 60_000L, now))
        assertEquals("3h ago", formatRelativeTime(now - 3 * 3_600_000L, now))
        assertEquals("2d ago", formatRelativeTime(now - 2 * 86_400_000L, now))
        assertEquals("2w ago", formatRelativeTime(now - 14 * 86_400_000L, now))
    }
}
