package com.koda.dev.core.data.skills

import org.junit.Assert.assertEquals
import org.junit.Test

class SkillFrontmatterParserTest {

    @Test
    fun `parses simple frontmatter name and quoted description`() {
        val md = """
            ---
            name: animate
            description: "Build smooth animations and transitions."
            ---

            # Animate
            Details here.
        """.trimIndent()

        val parsed = SkillFrontmatterParser.parse(md, fallbackSlug = "fallback")
        assertEquals("animate", parsed.name)
        assertEquals("Build smooth animations and transitions.", parsed.description)
    }

    @Test
    fun `parses multiline folded description`() {
        val md = """
            ---
            name: web-design-guidelines
            description: >
              Review UI code for accessibility, contrast,
              and Web Interface Guidelines compliance.
            ---

            Body content
        """.trimIndent()

        val parsed = SkillFrontmatterParser.parse(md, fallbackSlug = "fallback")
        assertEquals("web-design-guidelines", parsed.name)
        assertEquals(
            "Review UI code for accessibility, contrast, and Web Interface Guidelines compliance.",
            parsed.description
        )
    }

    @Test
    fun `falls back to slug and first paragraph when frontmatter is absent`() {
        val md = """
            # Title Heading

            Follow these coding standards when editing Kotlin files.

            More text below.
        """.trimIndent()

        val parsed = SkillFrontmatterParser.parse(md, fallbackSlug = "kotlin-style")
        assertEquals("kotlin-style", parsed.name)
        assertEquals("Follow these coding standards when editing Kotlin files.", parsed.description)
    }
}
