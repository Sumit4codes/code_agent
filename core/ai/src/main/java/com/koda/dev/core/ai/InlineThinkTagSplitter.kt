package com.koda.dev.core.ai

/**
 * Splits streaming model content deltas into thinking vs visible text segments when providers
 * embed `<think>...</think>` inline inside `delta.content` (common across Qwen3, DeepSeek-R1
 * distills, Ollama, LM Studio, and NVIDIA NIM endpoints), handling tags split across chunks.
 */
internal class InlineThinkTagSplitter {
    private val buffer = StringBuilder()
    private var insideThink = false
    private var started = false

    fun process(chunk: String, emitThinking: (String) -> Unit, emitText: (String) -> Unit) {
        if (chunk.isEmpty()) return
        buffer.append(chunk)

        while (buffer.isNotEmpty()) {
            if (!started) {
                // Trim leading whitespace before detecting an initial <think> block cleanly
                val firstNonWs = buffer.indexOfFirst { !it.isWhitespace() }
                if (firstNonWs == -1) {
                    // Only whitespace so far: wait in case <think> comes next
                    if (buffer.length > 32) {
                        started = true
                    } else {
                        return
                    }
                } else {
                    if (startsWithPartialTag(buffer, firstNonWs, OPEN_TAG)) {
                        // Incomplete "<think>" prefix — wait for more bytes
                        return
                    }
                    started = true
                    if (buffer.startsWith(OPEN_TAG, startIndex = firstNonWs)) {
                        buffer.delete(0, firstNonWs + OPEN_TAG.length)
                        insideThink = true
                        // Trim a single leading newline immediately after <think>
                        if (buffer.startsWith("\n")) buffer.deleteCharAt(0)
                        continue
                    }
                }
            }

            if (insideThink) {
                val closeIdx = buffer.indexOf(CLOSE_TAG)
                if (closeIdx >= 0) {
                    if (closeIdx > 0) {
                        emitThinking(buffer.substring(0, closeIdx))
                    }
                    buffer.delete(0, closeIdx + CLOSE_TAG.length)
                    insideThink = false
                    while (buffer.isNotEmpty() && (buffer[0] == '\n' || buffer[0] == '\r')) {
                        buffer.deleteCharAt(0)
                    }
                    continue
                }
                val safeFlushEnd = safePrefixFlushBoundary(buffer, CLOSE_TAG)
                if (safeFlushEnd > 0) {
                    emitThinking(buffer.substring(0, safeFlushEnd))
                    buffer.delete(0, safeFlushEnd)
                }
                return
            } else {
                val openIdx = buffer.indexOf(OPEN_TAG)
                if (openIdx >= 0) {
                    if (openIdx > 0) {
                        emitText(buffer.substring(0, openIdx))
                    }
                    buffer.delete(0, openIdx + OPEN_TAG.length)
                    insideThink = true
                    if (buffer.startsWith("\n")) buffer.deleteCharAt(0)
                    continue
                }
                val safeFlushEnd = safePrefixFlushBoundary(buffer, OPEN_TAG)
                if (safeFlushEnd > 0) {
                    emitText(buffer.substring(0, safeFlushEnd))
                    buffer.delete(0, safeFlushEnd)
                }
                return
            }
        }
    }

    fun flush(emitThinking: (String) -> Unit, emitText: (String) -> Unit) {
        if (buffer.isEmpty()) return
        val remaining = buffer.toString()
        buffer.clear()
        if (insideThink) {
            emitThinking(remaining)
        } else {
            emitText(remaining)
        }
    }

    companion object {
        private const val OPEN_TAG = "<think>"
        private const val CLOSE_TAG = "</think>"

        private fun startsWithPartialTag(sb: StringBuilder, startIndex: Int, tag: String): Boolean {
            val remaining = sb.length - startIndex
            if (remaining <= 0 || remaining >= tag.length) return false
            for (i in 0 until remaining) {
                if (sb[startIndex + i] != tag[i]) return false
            }
            return true
        }

        private fun safePrefixFlushBoundary(sb: StringBuilder, tag: String): Int {
            val len = sb.length
            val maxTail = minOf(tag.length - 1, len)
            for (tailLen in maxTail downTo 1) {
                var matches = true
                val start = len - tailLen
                for (i in 0 until tailLen) {
                    if (sb[start + i] != tag[i]) {
                        matches = false
                        break
                    }
                }
                if (matches) {
                    return start
                }
            }
            return len
        }
    }
}
