package com.koda.dev.core.model

/**
 * Shared contract for per-session Quick Chat (scratch) workspaces stored in app-private storage.
 * Using a reserved ID prefix keeps the existing Room `projects` schema unchanged.
 */
object QuickChatWorkspace {
    const val ID_PREFIX = "quick_chat_"
    const val DIR_NAME = "quick_chats"
    const val DEFAULT_NAME = "Quick Chat"

    fun isQuickChat(projectId: String?): Boolean =
        projectId?.startsWith(ID_PREFIX) == true

    fun isQuickChat(project: Project): Boolean = isQuickChat(project.id)
}
