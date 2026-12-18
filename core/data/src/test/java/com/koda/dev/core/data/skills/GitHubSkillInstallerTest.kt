package com.koda.dev.core.data.skills

import android.content.SharedPreferences
import com.koda.dev.core.data.GitConfigPreferencesRepository
import com.koda.dev.core.model.GitCredentialEntry
import com.koda.dev.core.model.GitGlobalConfig
import com.koda.dev.core.model.GitHostCredentialMeta
import com.koda.dev.core.model.GitHubSkillSource
import com.koda.dev.core.model.GitSshKeyInfo
import com.koda.dev.core.model.RemoteSkillCandidate
import com.koda.dev.core.model.SkillScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GitHubSkillInstallerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `search discover install toggle update and remove work for project and global scopes`() = runTest {
        val capturedAuthByHost = mutableListOf<Pair<String, String?>>()
        var versionCounter = 1
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                capturedAuthByHost.add(req.url.host to req.header("Authorization"))
                val url = req.url.toString()
                val body = when {
                    url.startsWith("https://api.github.com/search/repositories") -> """
                        {
                          "items": [
                            {
                              "full_name": "acme/agent-skills",
                              "name": "agent-skills",
                              "owner": { "login": "acme" },
                              "description": "Reusable skills",
                              "stargazers_count": 420,
                              "default_branch": "main",
                              "html_url": "https://github.com/acme/agent-skills"
                            }
                          ]
                        }
                    """.trimIndent()
                    url == "https://api.github.com/repos/acme/agent-skills" -> """
                        { "default_branch": "main" }
                    """.trimIndent()
                    url.startsWith("https://api.github.com/repos/acme/agent-skills/git/trees/main") -> """
                        {
                          "truncated": false,
                          "tree": [
                            { "path": "skills/kotlin-audit/SKILL.md", "type": "blob", "size": 120 },
                            { "path": "skills/kotlin-audit/scripts/check.sh", "type": "blob", "size": 30 },
                            { "path": "skills/kotlin-audit/references/guide.md", "type": "blob", "size": 45 },
                            { "path": "skills/other/SKILL.md", "type": "blob", "size": 80 }
                          ]
                        }
                    """.trimIndent()
                    url == "https://raw.githubusercontent.com/acme/agent-skills/main/skills/kotlin-audit/SKILL.md" -> """
                        ---
                        name: kotlin-audit
                        description: Project Kotlin audit v$versionCounter
                        ---
                        Run audit instructions v$versionCounter.
                    """.trimIndent()
                    url == "https://raw.githubusercontent.com/acme/agent-skills/main/skills/kotlin-audit/scripts/check.sh" ->
                        "#!/bin/sh\necho ok\n"
                    url == "https://raw.githubusercontent.com/acme/agent-skills/main/skills/kotlin-audit/references/guide.md" ->
                        "# Reference Guide\n"
                    url == "https://raw.githubusercontent.com/acme/agent-skills/main/skills/other/SKILL.md" -> """
                        ---
                        name: other
                        description: Other skill
                        ---
                        Other body
                    """.trimIndent()
                    else -> null
                }

                if (body == null) {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("Not Found".toResponseBody("text/plain".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                }
            })
            .build()

        val filesRoot = tempFolder.newFolder("files")
        val projectRoot = tempFolder.newFolder("project")
        val prefs = InMemorySharedPreferences()
        val discovery = WorkspaceSkillDiscovery(filesRoot) { prefs }
        val driftLogs = mutableListOf<String>()
        val installer = GitHubSkillInstaller(
            discovery = discovery,
            gitConfigRepository = FakeGitConfigRepo("ghp_secret_pat"),
            httpClient = fakeClient,
            driftLogger = { driftLogs.add(it) }
        )

        // 1. Search repos & verify GitHub PAT is ONLY sent to api.github.com (never raw.githubusercontent.com)
        val searchResults = installer.searchGitHubRepositories("kotlin").getOrThrow()
        assertEquals(1, searchResults.size)
        assertEquals("acme/agent-skills", searchResults.first().fullName)

        // 2. Discover skills
        val pack = installer.discoverSkills(
            GitHubSkillSource(owner = "acme", repo = "agent-skills", rawInput = "acme/agent-skills")
        ).getOrThrow()
        assertEquals(2, pack.candidates.size)
        val auditCandidate = pack.candidates.first { it.slug == "kotlin-audit" }
        assertTrue(auditCandidate.hasScripts)

        // 3. Install to PROJECT scope
        val installedProject = installer.installSkill(
            scope = SkillScope.PROJECT,
            projectDir = projectRoot,
            source = pack.resolvedSource,
            candidate = auditCandidate
        ).getOrThrow()
        assertEquals(SkillScope.PROJECT, installedProject.scope)
        assertTrue(File(projectRoot, ".agents/skills/kotlin-audit/SKILL.md").exists())
        assertTrue(File(projectRoot, ".agents/skills/kotlin-audit/references/guide.md").exists())
        assertTrue(File(projectRoot, "skills-lock.json").exists())

        // Verify raw downloads never received Authorization header
        val rawAuths = capturedAuthByHost.filter { it.first == "raw.githubusercontent.com" }
        assertTrue(rawAuths.isNotEmpty())
        assertTrue(rawAuths.all { it.second == null })
        val apiAuths = capturedAuthByHost.filter { it.first == "api.github.com" }
        assertTrue(apiAuths.all { it.second == "Bearer ghp_secret_pat" })

        // 4. Install same slug to GLOBAL scope and verify PROJECT wins when both enabled
        val globalInstalled = installer.installSkill(
            scope = SkillScope.GLOBAL,
            projectDir = null,
            source = pack.resolvedSource,
            candidate = pack.candidates.first { it.slug == "other" }
        ).getOrThrow()
        assertEquals(SkillScope.GLOBAL, globalInstalled.scope)
        assertTrue(File(filesRoot, "global_skills/other/SKILL.md").exists())

        val globalSameSlug = installer.installSkill(
            scope = SkillScope.GLOBAL,
            projectDir = null,
            source = pack.resolvedSource,
            candidate = auditCandidate
        ).getOrThrow()
        assertEquals(SkillScope.GLOBAL, globalSameSlug.scope)

        val effective = discovery.getEffectiveEnabledSkills(projectRoot)
        assertEquals(2, effective.size)
        val effectiveAudit = effective.first { it.slug == "kotlin-audit" }
        assertEquals(SkillScope.PROJECT, effectiveAudit.scope)

        // Prompt summary contains skill names & relative paths
        val promptBlock = discovery.formatAvailableSkillsPrompt(effective)
        assertTrue(promptBlock.contains("kotlin-audit"))
        assertTrue(promptBlock.contains("read_skill"))

        // Resolve companion file safely and reject traversal
        val companion = discovery.resolveSkillFile(projectRoot, "kotlin-audit", "references/guide.md")
        assertNotNull(companion)
        assertTrue(companion!!.content.contains("Reference Guide"))
        assertNull(discovery.resolveSkillFile(projectRoot, "kotlin-audit", "../../etc/passwd"))

        // 5. Update skill picks up v2; the changed content is flagged as integrity drift
        versionCounter = 2
        val updated = installer.updateSkill(SkillScope.PROJECT, projectRoot, installedProject).getOrThrow()
        assertTrue(updated.installed.description.contains("v2"))
        assertTrue(updated.integrityDrift)
        assertTrue(driftLogs.any { it.contains("integrity drift") })

        // 6. Toggle off & remove
        discovery.setSkillEnabled(SkillScope.PROJECT, projectRoot, "kotlin-audit", enabled = false)
        assertFalse(discovery.listInstalledSkills(SkillScope.PROJECT, projectRoot).first { it.slug == "kotlin-audit" }.isEnabled)

        installer.removeSkill(SkillScope.PROJECT, projectRoot, "kotlin-audit").getOrThrow()
        assertFalse(File(projectRoot, ".agents/skills/kotlin-audit").exists())
    }

    @Test
    fun `install rejects traversal paths in candidate files`() = runTest {
        val filesRoot = tempFolder.newFolder("files_sec")
        val prefs = InMemorySharedPreferences()
        val discovery = WorkspaceSkillDiscovery(filesRoot) { prefs }
        val installer = GitHubSkillInstaller(
            discovery = discovery,
            httpClient = fakeClientResponding { url ->
                if (url == "https://api.github.com/repos/acme/repo") """{ "default_branch": "main" }""" else null
            }
        )

        val maliciousCandidate = RemoteSkillCandidate(
            slug = "bad-skill",
            name = "bad-skill",
            description = "bad",
            skillMdPath = "skills/bad-skill/SKILL.md",
            directoryPath = "skills/bad-skill",
            files = listOf(
                "SKILL.md",
                "../../escape.txt"
            ),
            hasScripts = false,
            rawSkillMdPreview = "# bad"
        )

        val result = installer.installSkill(
            scope = SkillScope.GLOBAL,
            projectDir = null,
            source = GitHubSkillSource("acme", "repo", ref = "main", rawInput = "acme/repo"),
            candidate = maliciousCandidate
        )
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is SecurityException)
        assertFalse(File(filesRoot, "escape.txt").exists())
    }

    @Test
    fun `install replaces a non-directory skills path with a real directory`() = runTest {
        val filesRoot = tempFolder.newFolder("files_nondir")
        val projectRoot = tempFolder.newFolder("project_nondir")
        val prefs = InMemorySharedPreferences()
        val discovery = WorkspaceSkillDiscovery(filesRoot) { prefs }
        val installer = GitHubSkillInstaller(
            discovery = discovery,
            httpClient = fakeClientResponding { url ->
                if (url == "https://api.github.com/repos/acme/repo") """{ "default_branch": "main" }""" else null
            }
        )

        // Simulates a symlink checked out as a plain file on Android shared storage.
        val blockingFile = File(projectRoot, ".agents/skills")
        blockingFile.parentFile!!.mkdirs()
        blockingFile.writeText("../skills")

        val candidate = RemoteSkillCandidate(
            slug = "demo",
            name = "demo",
            description = "demo",
            skillMdPath = "skills/demo/SKILL.md",
            directoryPath = "",
            files = listOf("SKILL.md"),
            hasScripts = false,
            rawSkillMdPreview = "# demo"
        )

        val installed = installer.installSkill(
            scope = SkillScope.PROJECT,
            projectDir = projectRoot,
            source = GitHubSkillSource("acme", "repo", ref = "main", rawInput = "acme/repo"),
            candidate = candidate
        ).getOrThrow()

        assertEquals("demo", installed.slug)
        assertTrue(File(projectRoot, ".agents/skills").isDirectory)
        assertTrue(File(projectRoot, ".agents/skills/demo/SKILL.md").exists())
        val backups = File(projectRoot, ".agents").listFiles()!!.filter { it.name.startsWith("skills.bak-") }
        assertEquals(1, backups.size)
        assertEquals("../skills", backups.single().readText())
    }

    @Test
    fun `install rejects explicit ref that does not match the default branch`() = runTest {
        val filesRoot = tempFolder.newFolder("files_explicit_ref")
        val projectRoot = tempFolder.newFolder("project_explicit_ref")
        val prefs = InMemorySharedPreferences()
        val discovery = WorkspaceSkillDiscovery(filesRoot) { prefs }
        val requestedUrls = mutableListOf<String>()
        val installer = GitHubSkillInstaller(
            discovery = discovery,
            httpClient = fakeClientResponding { url ->
                requestedUrls.add(url)
                if (url == "https://api.github.com/repos/acme/agent-skills") """{ "default_branch": "main" }""" else null
            }
        )

        val result = installer.installSkill(
            scope = SkillScope.PROJECT,
            projectDir = projectRoot,
            source = GitHubSkillSource(
                owner = "acme",
                repo = "agent-skills",
                ref = "attacker-branch",
                rawInput = "https://github.com/acme/agent-skills/tree/attacker-branch"
            ),
            candidate = RemoteSkillCandidate(
                slug = "demo",
                name = "demo",
                description = "demo",
                skillMdPath = "skills/demo/SKILL.md",
                directoryPath = "skills/demo",
                files = listOf("SKILL.md"),
                hasScripts = false,
                rawSkillMdPreview = "# demo"
            )
        )

        assertTrue(result.isFailure)
        val error = result.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertTrue(error?.message?.contains("Explicit ref not allowed") == true)

        // Rejection happens before staging or download: nothing is written anywhere
        // and the attacker branch is never fetched from the raw CDN.
        assertFalse(File(projectRoot, ".agents").exists())
        assertFalse(File(projectRoot, "skills-lock.json").exists())
        assertFalse(File(filesRoot, "global_skills").exists())
        assertTrue(requestedUrls.none { it.contains("attacker-branch") })
        assertTrue(requestedUrls.none { it.startsWith("https://raw.githubusercontent.com") })
    }

    @Test
    fun `install without ref resolves and uses the default branch`() = runTest {
        val filesRoot = tempFolder.newFolder("files_default_branch")
        val prefs = InMemorySharedPreferences()
        val discovery = WorkspaceSkillDiscovery(filesRoot) { prefs }
        val requestedUrls = mutableListOf<String>()
        val installer = GitHubSkillInstaller(
            discovery = discovery,
            httpClient = fakeClientResponding { url ->
                requestedUrls.add(url)
                when (url) {
                    "https://api.github.com/repos/acme/agent-skills" -> """{ "default_branch": "release-stable" }"""
                    // The blank preview below forces the raw fetch, which must target
                    // the resolved default branch; any other ref 404s.
                    "https://raw.githubusercontent.com/acme/agent-skills/release-stable/skills/demo/SKILL.md" ->
                        "---\nname: demo\ndescription: Demo skill\n---\nRelease body\n"
                    else -> null
                }
            }
        )

        val installed = installer.installSkill(
            scope = SkillScope.GLOBAL,
            projectDir = null,
            source = GitHubSkillSource(owner = "acme", repo = "agent-skills", ref = null, rawInput = "acme/agent-skills"),
            candidate = RemoteSkillCandidate(
                slug = "demo",
                name = "demo",
                description = "demo",
                skillMdPath = "skills/demo/SKILL.md",
                directoryPath = "skills/demo",
                files = listOf("SKILL.md"),
                hasScripts = false,
                rawSkillMdPreview = ""
            )
        ).getOrThrow()

        assertEquals("demo", installed.slug)
        val skillFile = File(filesRoot, "global_skills/demo/SKILL.md")
        assertTrue(skillFile.exists())
        assertTrue(skillFile.readText().contains("Release body"))
        assertTrue(requestedUrls.contains("https://raw.githubusercontent.com/acme/agent-skills/release-stable/skills/demo/SKILL.md"))
    }

    @Test
    fun `install surfaces default-branch resolution errors instead of the explicit-ref message`() = runTest {
        val filesRoot = tempFolder.newFolder("files_resolution_error")
        val prefs = InMemorySharedPreferences()
        val discovery = WorkspaceSkillDiscovery(filesRoot) { prefs }
        val installer = GitHubSkillInstaller(
            discovery = discovery,
            httpClient = fakeClientResponding { null } // every endpoint 404s
        )
        val candidate = RemoteSkillCandidate(
            slug = "demo",
            name = "demo",
            description = "demo",
            skillMdPath = "skills/demo/SKILL.md",
            directoryPath = "skills/demo",
            files = listOf("SKILL.md"),
            hasScripts = false,
            rawSkillMdPreview = "# demo"
        )

        val withoutRef = installer.installSkill(
            scope = SkillScope.GLOBAL,
            projectDir = null,
            source = GitHubSkillSource("acme", "agent-skills", ref = null, rawInput = "acme/agent-skills"),
            candidate = candidate
        )
        assertTrue(withoutRef.isFailure)
        val withoutRefMessage = withoutRef.exceptionOrNull()?.message.orEmpty()
        assertTrue(withoutRefMessage.contains("404"))
        assertFalse(withoutRefMessage.contains("Explicit ref"))

        // Even with an explicit ref present, a failed resolution surfaces the real cause.
        val withRef = installer.installSkill(
            scope = SkillScope.GLOBAL,
            projectDir = null,
            source = GitHubSkillSource("acme", "agent-skills", ref = "attacker-branch", rawInput = "acme/agent-skills"),
            candidate = candidate
        )
        assertTrue(withRef.isFailure)
        val withRefMessage = withRef.exceptionOrNull()?.message.orEmpty()
        assertTrue(withRefMessage.contains("404"))
        assertFalse(withRefMessage.contains("Explicit ref"))
    }

    @Test
    fun `update detects integrity drift when remote content changed`() = runTest {
        val filesRoot = tempFolder.newFolder("files_drift")
        val prefs = InMemorySharedPreferences()
        val discovery = WorkspaceSkillDiscovery(filesRoot) { prefs }
        val driftLogs = mutableListOf<String>()
        var version = 1
        val installer = GitHubSkillInstaller(
            discovery = discovery,
            httpClient = fakeClientResponding { url ->
                when {
                    url == "https://api.github.com/repos/acme/agent-skills" -> """{ "default_branch": "main" }"""
                    url.startsWith("https://api.github.com/repos/acme/agent-skills/git/trees/main") -> """
                        {
                          "truncated": false,
                          "tree": [
                            { "path": "skills/demo/SKILL.md", "type": "blob", "size": 120 }
                          ]
                        }
                    """.trimIndent()
                    url == "https://raw.githubusercontent.com/acme/agent-skills/main/skills/demo/SKILL.md" -> """
                        ---
                        name: demo
                        description: Demo skill v$version
                        ---
                        Body v$version
                    """.trimIndent()
                    else -> null
                }
            },
            driftLogger = { driftLogs.add(it) }
        )
        val source = GitHubSkillSource("acme", "agent-skills", rawInput = "acme/agent-skills")
        val v1Preview = """
            ---
            name: demo
            description: Demo skill v$version
            ---
            Body v$version
        """.trimIndent()

        val installed = installer.installSkill(
            scope = SkillScope.GLOBAL,
            projectDir = null,
            source = source,
            candidate = RemoteSkillCandidate(
                slug = "demo",
                name = "demo",
                description = "demo",
                skillMdPath = "skills/demo/SKILL.md",
                directoryPath = "skills/demo",
                files = listOf("SKILL.md"),
                hasScripts = false,
                rawSkillMdPreview = v1Preview
            )
        ).getOrThrow()
        assertEquals("Demo skill v1", installed.description)
        assertTrue(driftLogs.isEmpty())

        // Upstream content changed: the update still proceeds but reports integrity drift
        version = 2
        val updated = installer.updateSkill(SkillScope.GLOBAL, null, installed).getOrThrow()
        assertTrue(updated.installed.description.contains("v2"))
        assertTrue(updated.integrityDrift)
        assertTrue(driftLogs.any { it.contains("integrity drift") && it.contains("demo") })
        assertTrue(File(filesRoot, "global_skills/demo/SKILL.md").readText().contains("v2"))

        // A second update with unchanged content reports no drift
        val stable = installer.updateSkill(SkillScope.GLOBAL, null, updated.installed).getOrThrow()
        assertFalse(stable.integrityDrift)
    }

    private fun fakeClientResponding(responder: (String) -> String?): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val body = responder(req.url.toString())
                if (body == null) {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("Not Found".toResponseBody("text/plain".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                }
            })
            .build()

    private class FakeGitConfigRepo(private val pat: String) : GitConfigPreferencesRepository {
        override val globalConfigFlow: StateFlow<GitGlobalConfig> = MutableStateFlow(GitGlobalConfig()).asStateFlow()
        override val credentialsFlow: StateFlow<List<GitHostCredentialMeta>> =
            MutableStateFlow<List<GitHostCredentialMeta>>(emptyList()).asStateFlow()
        override val sshKeyInfoFlow: StateFlow<GitSshKeyInfo?> = MutableStateFlow<GitSshKeyInfo?>(null).asStateFlow()

        override fun getGlobalConfig(): GitGlobalConfig = GitGlobalConfig()
        override fun getCredentialsMeta(): List<GitHostCredentialMeta> = emptyList()
        override fun getAllCredentialEntries(): List<GitCredentialEntry> =
            listOf(GitCredentialEntry("github.com", "user", pat))
        override fun getHostToken(host: String): String? =
            if (host.equals("github.com", ignoreCase = true)) pat else null
        override fun getSshKeyInfo(): GitSshKeyInfo? = null
        override fun getSshPrivateKey(): String? = null
        override suspend fun saveGlobalConfig(config: GitGlobalConfig) {}
        override suspend fun saveHostCredential(host: String, username: String, token: String) {}
        override suspend fun removeHostCredential(host: String) {}
        override suspend fun saveSshKeyPair(info: GitSshKeyInfo, privateKeyPem: String) {}
        override suspend fun removeSshKeyPair() {}
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val map = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = map.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? {
            @Suppress("UNCHECKED_CAST")
            return (map[key] as? Set<String>)?.toMutableSet() ?: defValues
        }
        override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = map.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
                if (key != null) pending[key] = values?.toSet()
            }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clearAll) map.clear()
                pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
            }
        }

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }
}
