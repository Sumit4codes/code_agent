package com.koda.dev.core.model

import kotlinx.serialization.Serializable

@Serializable
data class Project(
    val id: String,
    val name: String,
    val treeUri: String,
    val lastOpened: Long
)

@Serializable
data class ChatSession(
    val id: String,
    val projectId: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Serializable
enum class AttachmentType {
    TEXT_FILE, IMAGE
}

@Serializable
data class ChatAttachment(
    val id: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val type: AttachmentType,
    val textContent: String? = null,
    val localFilePath: String? = null,
    val isTruncated: Boolean = false
)

@Serializable
data class Message(
    val id: String,
    val sessionId: String,
    val role: MessageRole,
    val content: String,
    val thinking: String? = null,
    val attachments: List<ChatAttachment> = emptyList(),
    val toolCalls: List<ToolCallData> = emptyList(),
    val toolCallId: String? = null,
    val timestamp: Long
)

@Serializable
enum class MessageRole {
    SYSTEM, USER, ASSISTANT, TOOL
}

@Serializable
data class ToolCallData(
    val id: String,
    val name: String,
    val arguments: String,
    val result: String? = null,
    val success: Boolean? = null,
    val durationMs: Long? = null
)

@Serializable
data class ActiveToolExecution(
    val id: String,
    val name: String,
    val arguments: String,
    val status: ToolExecutionStatus = ToolExecutionStatus.RUNNING,
    val output: String = "",
    val startTime: Long = System.currentTimeMillis(),
    val durationMs: Long? = null
)

@Serializable
enum class ToolExecutionStatus {
    RUNNING, SUCCESS, ERROR
}

@Serializable
data class PendingChange(
    val id: String,
    val sessionId: String,
    val filePath: String,
    val changeType: ChangeType,
    val originalContent: String? = null,
    val proposedContent: String? = null,
    val createdAt: Long,
    val status: ChangeStatus = ChangeStatus.PENDING,
    val originalHash: String? = null,
    val proposedHash: String? = null
)

@Serializable
enum class ChangeType {
    EDIT, CREATE, DELETE
}

@Serializable
enum class ChangeStatus {
    PENDING, APPROVED, REJECTED, APPLIED
}

@Serializable
data class ProviderConfig(
    val id: String,
    val providerType: ProviderType,
    val name: String,
    val model: String,
    val baseUrl: String,
    val temperature: Float = 0.7f,
    val maxTokens: Int = 4096,
    val systemPrompt: String? = null,
    val isDefault: Boolean = false
)

@Serializable
enum class ProviderType {
    OPENAI_COMPATIBLE, ANTHROPIC, ANTIROUTE, NVIDIA_NIM
}

@Serializable
data class DiffHunk(
    val oldStartLine: Int,
    val oldLineCount: Int,
    val newStartLine: Int,
    val newLineCount: Int,
    val lines: List<DiffLine>
)

@Serializable
enum class DiffLineType {
    CONTEXT, ADDITION, DELETION
}

@Serializable
data class DiffLine(
    val type: DiffLineType,
    val content: String,
    val oldLineNumber: Int? = null,
    val newLineNumber: Int? = null
)
