package com.koda.dev.core.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditResolverTest {

    @Test
    fun `targeted edit with exact old_content replaces only target block`() {
        val original = """
            fun main() {
                var x = 0
                while (x < 10) {
                    x++
                }
                println(x)
            }
        """.trimIndent()

        val oldContent = """
                while (x < 10) {
                    x++
                }
        """.trimIndent()

        val newContent = """
                while (x < 10) {
                    // increment counter
                    x++
                }
        """.trimIndent()

        val result = EditResolver.resolveEdit(
            originalContent = original,
            newContent = newContent,
            oldContent = oldContent
        )

        assertTrue(result.success)
        assertTrue(result.proposedContent.contains("fun main() {"))
        assertTrue(result.proposedContent.contains("// increment counter"))
        assertTrue(result.proposedContent.contains("println(x)"))
    }

    @Test
    fun `targeted edit with nonexistent old_content fails gracefully`() {
        val original = "val a = 1\nval b = 2\n"
        val result = EditResolver.resolveEdit(
            originalContent = original,
            newContent = "val c = 3",
            oldContent = "nonexistent code"
        )
        assertFalse(result.success)
        assertTrue(result.errorMessage?.contains("Could not find 'old_content'") == true)
    }

    @Test
    fun `snippet without old_content preserves surrounding code for while loop edit`() {
        // This reproduces the exact bug reported by the user!
        val original = """
            import java.io.*

            class Runner {
                fun run() {
                    var i = 0
                    while (i < 10) {
                        i++
                    }
                    println("Done")
                }
            }
        """.trimIndent()

        val snippet = """
                    while (i < 10) {
                        // added comment in while loop
                        i++
                    }
        """.trimIndent()

        val result = EditResolver.resolveEdit(
            originalContent = original,
            newContent = snippet,
            oldContent = null
        )

        assertTrue(result.success)
        // Verify surrounding code was NOT removed
        assertTrue("Header preserved", result.proposedContent.contains("import java.io.*"))
        assertTrue("Class preserved", result.proposedContent.contains("class Runner {"))
        assertTrue("Method preserved", result.proposedContent.contains("fun run() {"))
        assertTrue("Var preserved", result.proposedContent.contains("var i = 0"))
        assertTrue("Comment added", result.proposedContent.contains("// added comment in while loop"))
        assertTrue("Footer preserved", result.proposedContent.contains("println(\"Done\")"))
    }

    @Test
    fun `placeholder comments splice into original content`() {
        val original = """
            fun step1() = 1
            fun step2() = 2
            fun step3() = 3
        """.trimIndent()

        val newWithPlaceholders = """
            // ... existing code ...
            fun step2() = 200
            // ... existing code ...
        """.trimIndent()

        val result = EditResolver.resolveEdit(
            originalContent = original,
            newContent = newWithPlaceholders,
            oldContent = null
        )

        assertTrue(result.success)
        assertTrue(result.proposedContent.contains("fun step1() = 1"))
        assertTrue(result.proposedContent.contains("fun step2() = 200"))
        assertTrue(result.proposedContent.contains("fun step3() = 3"))
    }

    @Test
    fun `full file replacement succeeds when header and footer match`() {
        val original = """
            package test
            fun greet() = "hello"
        """.trimIndent()

        val replacement = """
            package test
            fun greet() = "world"
        """.trimIndent()

        val result = EditResolver.resolveEdit(
            originalContent = original,
            newContent = replacement,
            oldContent = null
        )

        assertTrue(result.success)
        assertEquals(replacement, result.proposedContent)
    }

    @Test
    fun `safety guard blocks catastrophic truncation when snippet cannot be anchored`() {
        val original = """
            line 1
            line 2
            line 3
            line 4
            line 5
            line 6
            line 7
            line 8
            line 9
            line 10
        """.trimIndent()

        val tinyUnanchoredSnippet = """
            completely new x
            completely new y
        """.trimIndent()

        val result = EditResolver.resolveEdit(
            originalContent = original,
            newContent = tinyUnanchoredSnippet,
            oldContent = null
        )

        assertFalse(result.success)
        assertTrue(result.errorMessage?.contains("Safety guard") == true)
    }

    @Test
    fun `exact targeted edit regression produces exact expected content`() {
        val original = "val a = 1\nval b = 2\nval c = 3\n"

        val result = EditResolver.resolveEdit(
            originalContent = original,
            newContent = "val b = 20",
            oldContent = "val b = 2"
        )

        assertTrue(result.success)
        assertEquals("val a = 1\nval b = 20\nval c = 3\n", result.proposedContent)
    }

    @Test
    fun `trailing whitespace differing old_content succeeds and preserves untouched CRLF lines`() {
        // Tab trailing-whitespace on the untouched middle line and CRLF endings everywhere
        // must survive byte-for-byte; only the matched line is replaced.
        val original = "val a = 1   \r\nval b = 2\t\r\nval c = 3\r\n"

        val result = EditResolver.resolveEdit(
            originalContent = original,
            newContent = "val a = 10",
            oldContent = "val a = 1 \r\n"
        )

        assertTrue(result.success)
        assertEquals("val a = 10\r\nval b = 2\t\r\nval c = 3\r\n", result.proposedContent)
    }

    @Test
    fun `trailing whitespace tier ignores missing final newline difference`() {
        // File has no final newline and the matched line carries trailing spaces in the file
        // but not in old_content; the untouched first line keeps its trailing spaces.
        val original = "val a = 1   \nval b = 2"

        val result = EditResolver.resolveEdit(
            originalContent = original,
            newContent = "val b = 20\n",
            oldContent = "val b = 2\n"
        )

        assertTrue(result.success)
        assertEquals("val a = 1   \nval b = 20\n", result.proposedContent)
    }

    @Test
    fun `smart quote old_content matches straight quote file content`() {
        val original = "val s = \"it's\"\nval t = 'keep'\n"

        val result = EditResolver.resolveEdit(
            originalContent = original,
            newContent = "val s = \"bye\"",
            oldContent = "val s = \u201Cit\u2019s\u201D"
        )

        assertTrue(result.success)
        assertEquals("val s = \"bye\"\nval t = 'keep'\n", result.proposedContent)
    }

    @Test
    fun `straight quote old_content matches smart quote file and untouched smart quotes are preserved`() {
        val original = "val s = \u201Chello\u201D\nval t = \u2018keep\u2019\n"

        val result = EditResolver.resolveEdit(
            originalContent = original,
            newContent = "val s = \"bye\"",
            oldContent = "val s = \"hello\""
        )

        assertTrue(result.success)
        // The untouched second line must keep its original curly quotes, not normalized ones.
        assertEquals("val s = \"bye\"\nval t = \u2018keep\u2019\n", result.proposedContent)
    }

    @Test
    fun `non-breaking space in old_content matches plain space in file`() {
        val original = "val x = 1\nval y = 2\n"

        val result = EditResolver.resolveEdit(
            originalContent = original,
            newContent = "val x = 10",
            oldContent = "val\u00A0x = 1"
        )

        assertTrue(result.success)
        assertEquals("val x = 10\nval y = 2\n", result.proposedContent)
    }

    @Test
    fun `unicode tier matches en dash and ellipsis variants`() {
        val original = "val label = \"a - b...\"\nval z = 0\n"

        val result = EditResolver.resolveEdit(
            originalContent = original,
            newContent = "val label = \"changed\"",
            oldContent = "val label = \"a \u2013 b\u2026\""
        )

        assertTrue(result.success)
        assertEquals("val label = \"changed\"\nval z = 0\n", result.proposedContent)
    }

    @Test
    fun `nonexistent unicode-normalized old_content still fails`() {
        val original = "val s = \"hello\"\n"

        val result = EditResolver.resolveEdit(
            originalContent = original,
            newContent = "val s = \"bye\"",
            oldContent = "val s = \u201Cgoodbye\u201D"
        )

        assertFalse(result.success)
        assertEquals(original, result.proposedContent)
        assertTrue(result.errorMessage?.contains("Could not find 'old_content'") == true)
    }

    @Test
    fun `ambiguous trailing whitespace match does not silently pick the first occurrence`() {
        // Both "val a = 1" lines match old_content once trailing whitespace is ignored
        // (old_content has more trailing spaces than either file line, so the exact tier
        // cannot match). The new tiers must refuse to guess instead of picking the first.
        val original = "val a = 1  \nval b = 2\nval a = 1   \nval c = 3\n"

        val result = EditResolver.resolveEdit(
            originalContent = original,
            newContent = "val a = 10",
            oldContent = "val a = 1    "
        )

        assertFalse(result.success)
        assertEquals(original, result.proposedContent)
        assertTrue(result.errorMessage?.contains("multiple") == true)
    }

    @Test
    fun `ambiguous unicode-normalized match does not silently pick the first occurrence`() {
        val original = "val s = \"hello\"\nval x = 1\nval s = \"hello\"\n"

        val result = EditResolver.resolveEdit(
            originalContent = original,
            newContent = "val s = \"bye\"",
            oldContent = "val s = \u201Chello\u201D"
        )

        assertFalse(result.success)
        assertEquals(original, result.proposedContent)
        assertTrue(result.errorMessage?.contains("multiple") == true)
    }

    @Test
    fun `newContent with smart quotes is inserted verbatim not normalized`() {
        val original = "val s = \"hello\"\nval t = 1\n"

        val result = EditResolver.resolveEdit(
            originalContent = original,
            newContent = "val s = \u201Cgoodbye \u2014 world\u201D",
            oldContent = "val s = \u201Chello\u201D"
        )

        assertTrue(result.success)
        assertEquals(
            "val s = \u201Cgoodbye \u2014 world\u201D\nval t = 1\n",
            result.proposedContent
        )
    }

    @Test
    fun `huge files skip the trimmed fallback and require an exact match`() {
        // More than 100k lines forces the O(origLines × oldLines) trimmed-line fallback to be
        // skipped (CPU bound); exact matches must still succeed on such files.
        val hugeOriginal = (1..100_001).joinToString("\n") { "val v$it = $it" }

        val exact = EditResolver.resolveEdit(
            originalContent = hugeOriginal,
            newContent = "val v50000 = 500000",
            oldContent = "val v50000 = 50000"
        )
        assertTrue(exact.success)
        assertTrue(exact.proposedContent.contains("val v50000 = 500000"))

        // An indentation-only (trimmed-tier) match would have succeeded via the fallback on
        // small files; on a huge file the fallback is skipped, so the edit fails instead.
        val trimmedOnly = EditResolver.resolveEdit(
            originalContent = hugeOriginal,
            newContent = "val v50001 = 1",
            oldContent = "    val v50001 = 50001"
        )
        assertFalse(trimmedOnly.success)
        assertTrue(trimmedOnly.errorMessage?.contains("Could not find 'old_content'") == true)
    }
}
