package com.koda.dev.core.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Detects semantic command repetition: the same operation failing with the same
 * error, possibly with cosmetic variations (leading env assignments, whitespace).
 * Mirrors the anti-polling guard for manage_task(status) in [AgentOrchestrator],
 * but for failing tool calls generally (see docs/ON_DEVICE_BUILD_CASE_STUDY.md CS-004).
 *
 * Lifecycle is intentionally per-run: one instance per AgentOrchestrator.run() call.
 */
internal class RepetitionGuard {

    private val failureCounts = mutableMapOf<String, Int>()

    /**
     * Records a failed tool call. Returns an anti-repetition notice to append to the
     * tool output when the same (tool, normalized command, error) combination has now
     * failed at least [FAILURE_THRESHOLD] times; otherwise null.
     */
    fun recordFailure(toolName: String, argumentsJson: String, output: String): String? {
        val signature = signature(toolName, argumentsJson, output)
        val count = (failureCounts[signature] ?: 0) + 1
        failureCounts[signature] = count
        if (count < FAILURE_THRESHOLD) return null
        val errorShort = output.lineSequence()
            .take(MAX_SIGNATURE_LINES)
            .firstOrNull { it.contains("error", ignoreCase = true) }
            ?.trim()
            ?.take(160)
            ?: "unknown error"
        return "[Anti-repetition guard]: This operation has failed $count times with the same " +
            "error ('$errorShort'). Do NOT retry variations of the same command — change the " +
            "approach (different flag, path, or tool), ask the user, or explain the blocker and stop."
    }

    /** A success for the same normalized command clears its failure history. */
    fun recordSuccess(toolName: String, argumentsJson: String) {
        val prefix = commandKey(toolName, argumentsJson) + "|"
        failureCounts.keys.removeAll { it.startsWith(prefix) }
    }

    private fun signature(toolName: String, argumentsJson: String, output: String): String =
        commandKey(toolName, argumentsJson) + "|" + errorSignature(output)

    private fun commandKey(toolName: String, argumentsJson: String): String =
        toolName + "|" + normalizeCommand(extractCommand(argumentsJson) ?: argumentsJson)

    private fun errorSignature(output: String): String =
        output.lineSequence()
            .take(MAX_SIGNATURE_LINES)
            .firstOrNull { it.contains("error", ignoreCase = true) }
            ?.trim()
            ?.lowercase()
            ?.take(160)
            ?: output.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.lowercase()?.take(160)
            ?: "unknown error"

    private fun extractCommand(argumentsJson: String): String? = runCatching {
        val obj = Json.parseToJsonElement(argumentsJson) as? JsonObject ?: return null
        obj["command"]?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    companion object {
        private const val FAILURE_THRESHOLD = 2
        private const val MAX_SIGNATURE_LINES = 8

        private val ENV_PREFIX = Regex("""^(export\s+)?[A-Z_][A-Z0-9_]*=\S+\s*(&&\s*)?""")
        private val WHITESPACE = Regex("""\s+""")

        /**
         * Normalizes a command for comparison: strips leading env assignments
         * (`FOO=bar cmd`, `export FOO=bar && cmd`) repeatedly and collapses
         * whitespace, so cosmetic variations of the same failing command collide.
         */
        internal fun normalizeCommand(command: String): String {
            var result = command.trim()
            while (true) {
                val stripped = result.replace(ENV_PREFIX, "").trim()
                if (stripped == result) break
                result = stripped
            }
            return result.replace(WHITESPACE, " ").lowercase()
        }
    }
}
