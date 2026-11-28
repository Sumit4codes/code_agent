package com.koda.dev.core.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class InlineThinkTagSplitterTest {

    @Test
    fun `routes split think tags to thinking callback and remaining text to text callback`() {
        val splitter = InlineThinkTagSplitter()
        val thinking = StringBuilder()
        val text = StringBuilder()

        val chunks = listOf(
            "  <thi",
            "nk>\nFirst step",
            " analysis\nSecond step</th",
            "ink>\n\nFinal answer here"
        )
        for (chunk in chunks) {
            splitter.process(chunk, { thinking.append(it) }, { text.append(it) })
        }
        splitter.flush({ thinking.append(it) }, { text.append(it) })

        assertEquals("First step analysis\nSecond step", thinking.toString())
        assertEquals("Final answer here", text.toString())
    }

    @Test
    fun `passes through normal non-thinking text cleanly`() {
        val splitter = InlineThinkTagSplitter()
        val thinking = StringBuilder()
        val text = StringBuilder()

        val chunks = listOf("Hello ", "world <b>test</b>", "!")
        for (chunk in chunks) {
            splitter.process(chunk, { thinking.append(it) }, { text.append(it) })
        }
        splitter.flush({ thinking.append(it) }, { text.append(it) })

        assertEquals("", thinking.toString())
        assertEquals("Hello world <b>test</b>!", text.toString())
    }
}
