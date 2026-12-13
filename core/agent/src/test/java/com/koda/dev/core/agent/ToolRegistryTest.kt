package com.koda.dev.core.agent

import com.koda.dev.core.model.ToolNames
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolRegistryTest {
    @Test
    fun `rename is not exposed as an available tool until executor supports it`() {
        assertFalse(ToolNames.ALL.contains(ToolNames.RENAME_FILE))
        assertFalse(ToolRegistry.allSpecs().any { it.name == ToolNames.RENAME_FILE })
    }

    @Test
    fun `ask_user is exposed with question and options required`() {
        val spec = ToolRegistry.allSpecs().firstOrNull { it.name == ToolNames.ASK_USER }
        assertNotNull(spec)
        assertTrue(ToolNames.ALL.contains(ToolNames.ASK_USER))
        assertTrue(spec!!.parameters.required.containsAll(listOf("question", "options")))
        assertTrue(spec.parameters.properties.keys.containsAll(listOf("question", "options", "allow_custom")))
    }

    @Test
    fun `get_device_metrics is exposed as a read-only tool with no required parameters`() {
        val spec = ToolRegistry.allSpecs().firstOrNull { it.name == ToolNames.GET_DEVICE_METRICS }
        assertNotNull(spec)
        assertTrue(ToolNames.ALL.contains(ToolNames.GET_DEVICE_METRICS))
        assertTrue(spec!!.parameters.required.isEmpty())
    }
}
