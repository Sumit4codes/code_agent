package com.koda.dev.core.data.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubSkillSourceParserTest {

    @Test
    fun `parses owner and repo shorthand`() {
        val parsed = GitHubSkillSourceParser.parse("anthropics/skills").getOrThrow()
        assertEquals("anthropics", parsed.owner)
        assertEquals("skills", parsed.repo)
        assertNull(parsed.ref)
        assertNull(parsed.subPath)
    }

    @Test
    fun `parses owner repo at skill shorthand`() {
        val parsed = GitHubSkillSourceParser.parse("emilkowalski/skills@emil-design-eng").getOrThrow()
        assertEquals("emilkowalski", parsed.owner)
        assertEquals("skills", parsed.repo)
        assertEquals("emil-design-eng", parsed.subPath)
    }

    @Test
    fun `parses github tree url with branch and subpath`() {
        val parsed = GitHubSkillSourceParser.parse(
            "https://github.com/vercel-labs/agent-skills/tree/main/skills/react-best-practices"
        ).getOrThrow()
        assertEquals("vercel-labs", parsed.owner)
        assertEquals("agent-skills", parsed.repo)
        assertEquals("main", parsed.ref)
        assertEquals("skills/react-best-practices", parsed.subPath)
    }

    @Test
    fun `parses github blob SKILL md url to parent skill directory`() {
        val parsed = GitHubSkillSourceParser.parse(
            "https://github.com/anthropics/skills/blob/main/skills/frontend-design/SKILL.md"
        ).getOrThrow()
        assertEquals("anthropics", parsed.owner)
        assertEquals("skills", parsed.repo)
        assertEquals("main", parsed.ref)
        assertEquals("skills/frontend-design", parsed.subPath)
    }

    @Test
    fun `parses npx skills add command with --skill flag`() {
        val parsed = GitHubSkillSourceParser.parse(
            "npx skills add obra/superpowers --skill systematic-debugging"
        ).getOrThrow()
        assertEquals("obra", parsed.owner)
        assertEquals("superpowers", parsed.repo)
        assertEquals("systematic-debugging", parsed.subPath)
    }

    @Test
    fun `rejects non-github host or http scheme or path traversal`() {
        assertTrue(GitHubSkillSourceParser.parse("https://evil.example.com/a/b").isFailure)
        assertTrue(GitHubSkillSourceParser.parse("http://github.com/a/b").isFailure)
        assertTrue(GitHubSkillSourceParser.parse("../secret/repo").isFailure)
        assertTrue(GitHubSkillSourceParser.parse("   ").isFailure)
    }
}
