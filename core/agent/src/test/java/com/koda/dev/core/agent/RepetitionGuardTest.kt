package com.koda.dev.core.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RepetitionGuardTest {

    private fun args(command: String): String =
        """{"command": "$command"}"""

    @Test
    fun firstFailureReturnsNullSecondIdenticalFailureReturnsNotice() {
        val guard = RepetitionGuard()
        val cmd = "/opt/android-sdk/cmdline-tools/latest/cmdline-tools/bin/sdkmanager --install platforms;android-37.2"
        val error = "Error: Could not determine SDK root.\nError: Either specify it explicitly with --sdk_root="

        assertNull(guard.recordFailure("execute_command", args(cmd), error))
        val notice = guard.recordFailure("execute_command", args(cmd), error)
        assertNotNull(notice)
        assertTrue(notice!!.contains("Anti-repetition guard"))
        assertTrue(notice.contains("failed 2 times"))
    }

    @Test
    fun cosmeticEnvVariationsStillCollide() {
        val guard = RepetitionGuard()
        val error = "Error: Could not determine SDK root."

        assertNull(
            guard.recordFailure(
                "execute_command",
                args("ANDROID_HOME=/opt/android-sdk /opt/android-sdk/cmdline-tools/latest/cmdline-tools/bin/sdkmanager --install x"),
                error
            )
        )
        val notice = guard.recordFailure(
            "execute_command",
            args("export   ANDROID_SDK_ROOT=/opt/android-sdk   &&   /opt/android-sdk/cmdline-tools/latest/cmdline-tools/bin/sdkmanager --install x"),
            error
        )
        assertNotNull(notice)
    }

    @Test
    fun differentCommandsOrErrorsDoNotTrigger() {
        val guard = RepetitionGuard()
        val error = "Error: Could not determine SDK root."

        assertNull(guard.recordFailure("execute_command", args("sdkmanager --install a"), error))
        // Different command, same error: first occurrence of this signature.
        assertNull(guard.recordFailure("execute_command", args("sdkmanager --install b"), error))
        // Same command, different error: first occurrence of this signature.
        assertNull(
            guard.recordFailure(
                "execute_command",
                args("sdkmanager --install a"),
                "Error: License not accepted."
            )
        )
    }

    @Test
    fun successClearsFailureHistoryForCommand() {
        val guard = RepetitionGuard()
        val cmd = "sdkmanager --install platforms;android-37.2"
        val error = "Error: Could not determine SDK root."

        assertNull(guard.recordFailure("execute_command", args(cmd), error))
        guard.recordSuccess("execute_command", args(cmd))
        // History cleared: next failure is treated as a first failure again.
        assertNull(guard.recordFailure("execute_command", args(cmd), error))
    }

    @Test
    fun normalizeCommandStripsEnvPrefixesAndCollapsesWhitespace() {
        assertEquals(
            "sdkmanager --install x",
            RepetitionGuard.normalizeCommand("  FOO=bar  export BAZ=qux &&  sdkmanager   --install  x ")
        )
        assertEquals(
            RepetitionGuard.normalizeCommand("sdkmanager --install x"),
            RepetitionGuard.normalizeCommand("SDK_ROOT=/opt/android-sdk sdkmanager --install x")
        )
    }
}
