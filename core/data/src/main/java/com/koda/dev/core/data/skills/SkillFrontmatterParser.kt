package com.koda.dev.core.data.skills

data class ParsedSkillMetadata(
    val name: String,
    val description: String
)

object SkillFrontmatterParser {

    fun parse(markdown: String, fallbackSlug: String): ParsedSkillMetadata {
        // Basic security: reject markdown with YAML explicit tags (!!)
        // which could be used for tag resolution attacks
        if (markdown.contains("!!")) {
            // Fall back to basic parsing but with limited fields
            return ParsedSkillMetadata(
                name = fallbackSlug.trim().ifBlank { "unnamed-skill" },
                description = "Workspace skill instructions."
            )
        }
        val normalized = markdown.replace("\r\n", "\n").trimStart()
        val lines = normalized.lines()
        var parsedName: String? = null
        var parsedDescription: String? = null
        var bodyStartLine = 0

        if (lines.firstOrNull()?.trim() == "---") {
            val endIndex = lines.drop(1).indexOfFirst { it.trim() == "---" }
            if (endIndex >= 0) {
                val fmLines = lines.subList(1, 1 + endIndex)
                bodyStartLine = endIndex + 2
                val fields = parseYamlKeyValues(fmLines)
                parsedName = fields["name"]?.trim()?.takeIf { it.isNotBlank() }
                parsedDescription = fields["description"]?.trim()?.takeIf { it.isNotBlank() }
            }
        }

        val fallbackName = parsedName ?: fallbackSlug.trim().ifBlank { "unnamed-skill" }
        val fallbackDesc = parsedDescription ?: extractFallbackDescription(lines.drop(bodyStartLine))
        return ParsedSkillMetadata(
            name = fallbackName,
            description = fallbackDesc
        )
    }

    private fun parseYamlKeyValues(lines: List<String>): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var currentKey: String? = null
        val currentValue = StringBuilder()

        fun flush() {
            val k = currentKey ?: return
            result[k] = unquoteYaml(currentValue.toString().trim())
            currentKey = null
            currentValue.clear()
        }

        for (rawLine in lines) {
            if (rawLine.isBlank()) {
                if (currentKey != null && currentValue.isNotEmpty()) {
                    currentValue.append(' ')
                }
                continue
            }
            val isIndented = rawLine.startsWith(" ") || rawLine.startsWith("\t")
            if (!isIndented && rawLine.contains(':')) {
                flush()
                val idx = rawLine.indexOf(':')
                val key = rawLine.substring(0, idx).trim().lowercase()
                val rest = rawLine.substring(idx + 1).trim()
                currentKey = key
                if (rest != "|" && rest != ">" && rest != "|-" && rest != ">-") {
                    currentValue.append(rest)
                }
            } else if (currentKey != null && isIndented) {
                val trimmed = rawLine.trim()
                if (trimmed.isNotEmpty()) {
                    if (currentValue.isNotEmpty()) currentValue.append(' ')
                    currentValue.append(trimmed)
                }
            }
        }
        flush()
        return result
    }

    private fun unquoteYaml(value: String): String {
        if (value.length >= 2 &&
            ((value.startsWith('"') && value.endsWith('"')) ||
                (value.startsWith('\'') && value.endsWith('\'')))
        ) {
            // Strip escape sequences that could be used for injection
            val cleaned = value.substring(1, value.length - 1)
                .replace("\\n", "\n")
                .replace("\\t", "\t")
                .replace("\\\\", "\\")
                .replace("\\\"", "\"")
                .replace("\\'", "'")
                .trim()
            // Reject if contains control characters or unusual non-ASCII sequences
            if (cleaned.any { it.code < 0x20 || it.code == 0x7F || it.code > 127 }) {
                return value // Return original on suspicious content
            }
            return cleaned
        }
        // For unquoted values, be conservative and return as-is
        // to avoid breaking legitimate skill descriptions
        return value
    }

    private fun extractFallbackDescription(bodyLines: List<String>): String {
        for (raw in bodyLines) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#") || line == "---") continue
            return line.take(240)
        }
        return "Workspace skill instructions."
    }
}
