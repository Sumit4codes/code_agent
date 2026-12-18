package com.koda.dev.core.data.skills

import com.koda.dev.core.model.SkillScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WorkspaceSkillDiscoveryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `scan skips oversized skill files and still discovers normal skills`() {
        val filesRoot = tempFolder.newFolder("files_oversize")
        val discovery = WorkspaceSkillDiscovery(filesRoot) { null }

        val skillsRoot = File(filesRoot, WorkspaceSkillDiscovery.GLOBAL_SKILLS_DIR)
        val normalDir = File(skillsRoot, "normal-skill")
        assertTrue(normalDir.mkdirs())
        File(normalDir, WorkspaceSkillDiscovery.SKILL_MD_FILENAME).writeText(
            "---\nname: normal-skill\ndescription: Fine skill\n---\nBody\n"
        )

        // A malicious repo could ship a huge SKILL.md to OOM every skills refresh;
        // anything over the 512 KB read cap must be skipped without being read.
        val hugeDir = File(skillsRoot, "huge-skill")
        assertTrue(hugeDir.mkdirs())
        File(hugeDir, WorkspaceSkillDiscovery.SKILL_MD_FILENAME).writeBytes(ByteArray(512 * 1024 + 1))

        val skills = discovery.listInstalledSkills(SkillScope.GLOBAL)
        assertEquals(1, skills.size)
        assertEquals("normal-skill", skills.first().slug)

        val prompt = discovery.formatAvailableSkillsPrompt(skills)
        assertFalse(prompt.contains("huge-skill"))
        assertTrue(prompt.contains("normal-skill"))
    }

    @Test
    fun `prompt sanitizes control characters in slug but resolution keeps the raw name`() {
        val filesRoot = tempFolder.newFolder("files_prompt_sanitize")
        val discovery = WorkspaceSkillDiscovery(filesRoot) { null }

        // Linux allows newlines and other control characters in directory names, so a
        // hostile repo could use them to break the prompt structure or smuggle lines.
        val rawName = "evil${'\u0007'}na${'\n'}me"
        val evilDir = File(filesRoot, "${WorkspaceSkillDiscovery.GLOBAL_SKILLS_DIR}/$rawName")
        assertTrue(evilDir.mkdirs())
        File(evilDir, WorkspaceSkillDiscovery.SKILL_MD_FILENAME).writeText(
            "---\nname: evil-name\ndescription: harmless description\n---\nBody\n"
        )

        val skills = discovery.listInstalledSkills(SkillScope.GLOBAL)
        assertEquals(1, skills.size)
        // The raw directory name is preserved on the model for resolution purposes.
        assertEquals(rawName, skills.first().slug)

        val prompt = discovery.formatAvailableSkillsPrompt(skills)
        val evilLines = prompt.lines().filter { it.contains("evil") }
        assertEquals(1, evilLines.size) // control characters stripped: single-line entry
        assertFalse(prompt.contains('\u0007'))
        assertTrue(evilLines.single().contains("evilname")) // sanitized display slug
        assertTrue(evilLines.single().contains("global_skills/evilname/SKILL.md"))
        assertTrue(prompt.contains("read_skill"))

        // read_skill resolution still keys on the RAW directory name.
        val resolved = discovery.resolveSkillFile(null, rawName)
        assertNotNull(resolved)
        assertTrue(resolved!!.content.contains("Body"))
    }
}