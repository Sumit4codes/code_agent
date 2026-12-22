package com.koda.dev.feature.chat.components

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koda.dev.core.model.AttachmentType
import com.koda.dev.core.model.ChatAttachment
import com.koda.dev.core.model.Message
import com.koda.dev.core.model.MessageRole
import com.koda.dev.core.model.PendingChange
import com.koda.dev.core.ui.components.MarkdownText
import com.koda.dev.core.ui.material.expressiveClickable
import com.koda.dev.core.ui.theme.LocalKodaSemanticColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun MessageItem(
    message: Message,
    modifier: Modifier = Modifier,
    isLive: Boolean = false,
    timelineEntries: List<TimelineEntry> = emptyList(),
    pendingChanges: List<PendingChange> = emptyList(),
    onApproveChange: ((PendingChange) -> Unit)? = null,
    onRejectChange: ((PendingChange) -> Unit)? = null,
    onRejectWithReason: ((PendingChange, String?) -> Unit)? = null,
    onOpenFullReview: ((PendingChange?) -> Unit)? = null
) {
    when (message.role) {
        MessageRole.USER -> UserMessageBubble(message = message, modifier = modifier)
        MessageRole.ASSISTANT -> AssistantMessageBubble(
            message = message,
            modifier = modifier,
            isLive = isLive,
            timelineEntries = timelineEntries,
            pendingChanges = pendingChanges,
            onApproveChange = onApproveChange,
            onRejectChange = onRejectChange,
            onRejectWithReason = onRejectWithReason,
            onOpenFullReview = onOpenFullReview
        )
        MessageRole.TOOL -> {
            // Tool results are seamlessly integrated into preceding Assistant AgentTimelineView
        }
        MessageRole.SYSTEM -> {
            // Minimal system notification
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                ) {
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

/**
 * Modern user message card matching the reference design:
 * Clean dark graphite container (#21262D), subtle border, high readability, right-aligned.
 */
@Composable
fun UserMessageBubble(
    message: Message,
    modifier: Modifier = Modifier
) {
    val clipboardManager = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    val isSteering = remember(message.content) {
        message.content.contains("<user_steering_guidance>")
    }
    val displayContent = remember(message.content, isSteering) {
        if (isSteering) {
            message.content
                .replace("<user_steering_guidance>", "")
                .replace("</user_steering_guidance>", "")
                .trim()
        } else {
            message.content
        }
    }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End
    ) {
        val bubbleShape = RoundedCornerShape(
            topStart = 20.dp,
            topEnd = 20.dp,
            bottomStart = 20.dp,
            bottomEnd = 6.dp
        )

        Surface(
            modifier = Modifier.widthIn(max = 560.dp),
            shape = bubbleShape,
            color = if (isSteering) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            tonalElevation = if (isSteering) 4.dp else 2.dp,
            border = BorderStroke(
                width = 1.dp,
                color = if (isSteering) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                }
            )
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (isSteering) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(bottom = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Navigation,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Mid-Run Steering",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp
                            ),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                if (message.attachments.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(bottom = if (displayContent.isNotBlank()) 8.dp else 0.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        message.attachments.forEach { attachment ->
                            SentAttachmentChip(attachment = attachment)
                        }
                    }
                }

                if (displayContent.isNotBlank()) {
                    Text(
                        text = displayContent,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 14.5.sp,
                            lineHeight = 21.sp
                        ),
                        color = if (isSteering) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun SentAttachmentChip(attachment: ChatAttachment) {
    val thumbBitmap by produceState<android.graphics.Bitmap?>(initialValue = null, attachment.localFilePath) {
        value = if (attachment.type == AttachmentType.IMAGE && !attachment.localFilePath.isNullOrBlank()) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(attachment.localFilePath!!)
                    com.koda.dev.feature.chat.decodeSampledBitmap(file)
                }.getOrNull()
            }
        } else null
    }

    val shape = RoundedCornerShape(10.dp)
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (thumbBitmap != null) {
                Image(
                    bitmap = thumbBitmap!!.asImageBitmap(),
                    contentDescription = attachment.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(6.dp))
                )
            } else {
                Icon(
                    imageVector = if (attachment.type == AttachmentType.IMAGE) Icons.Default.Image else Icons.Default.Description,
                    contentDescription = null,
                    tint = if (attachment.type == AttachmentType.IMAGE) MaterialTheme.colorScheme.secondary else LocalKodaSemanticColors.current.diffAdded,
                    modifier = Modifier.size(15.dp)
                )
            }

            Column(modifier = Modifier.widthIn(max = 160.dp)) {
                Text(
                    text = attachment.name,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = formatAttachmentBytes(attachment.sizeBytes),
                    fontSize = 9.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Modern assistant message stream representation matching the reference design:
 * Flows directly in the stream without bounding boxes or robot avatars.
 * - Collapsible "Worked for Xm ⌄" timeline for background steps
 * - "N file(s) changed +X -Y [Review]" diff pill
 * - Direct markdown text
 * - Clean footer with relative time and action buttons
 */
@Composable
fun AssistantMessageBubble(
    message: Message,
    modifier: Modifier = Modifier,
    isLive: Boolean = false,
    timelineEntries: List<TimelineEntry> = emptyList(),
    pendingChanges: List<PendingChange> = emptyList(),
    onApproveChange: ((PendingChange) -> Unit)? = null,
    onRejectChange: ((PendingChange) -> Unit)? = null,
    onRejectWithReason: ((PendingChange, String?) -> Unit)? = null,
    onOpenFullReview: ((PendingChange?) -> Unit)? = null
) {
    // NOTE: onApproveChange/onRejectChange/onRejectWithReason cannot be forwarded further:
    // AgentTimelineView (the only tool-call renderer used here) exposes no such callbacks
    // and renders text steps only, so the inline diff card is not reachable from this bubble.
    val clipboardManager = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    val relativeTime = remember(message.timestamp) {
        formatRelativeTime(message.timestamp)
    }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 1. Collapsible Activity Timeline with interleaved reasoning ("Worked for 1m ⌄")
        val hasTimelineEntries = timelineEntries.isNotEmpty()
        val hasToolCalls = message.toolCalls.isNotEmpty()
        if (hasToolCalls) {
            AgentTimelineView(
                toolCalls = message.toolCalls,
                isLive = isLive,
                messageId = message.id,
                timelineEntries = timelineEntries
            )
        } else if (!message.thinking.isNullOrBlank() || hasTimelineEntries) {
            val standaloneThinking = message.thinking?.takeIf { it.isNotBlank() }
                ?: timelineEntries.filterIsInstance<TimelineEntry.Thought>().joinToString("\n\n") { it.text }
            if (standaloneThinking.isNotBlank()) {
                ThinkingProcessCard(
                    thinkingText = standaloneThinking,
                    isLive = false,
                    autoCollapse = true,
                    blockKey = "thinking_${message.id}"
                )
            }
        }

        // 2. Diff Review Pill ("1 file changed +103 -22  ›   [ Review ]")
        if (pendingChanges.isNotEmpty()) {
            FileChangesPill(
                pendingChanges = pendingChanges,
                onOpenFullReview = { onOpenFullReview?.invoke(null) }
            )
        }

        // 3. Assistant Output Markdown Text
        if (message.content.isNotBlank()) {
            MarkdownText(content = message.content)
        }

        // 3b. Inline images produced by browser_screenshot or show_image
        val imageAttachments = remember(message.attachments) {
            message.attachments.filter { it.type == AttachmentType.IMAGE }
        }
        if (imageAttachments.isNotEmpty()) {
            AssistantImageGallery(images = imageAttachments)
        }

        // 4. Clean Turn Footer: Relative timestamp + Copy action
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (relativeTime.isNotBlank()) {
                Text(
                    text = relativeTime,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 11.5.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
                )
                Spacer(modifier = Modifier.width(12.dp))
            }

            val semanticColors = LocalKodaSemanticColors.current
            // Copy action button
            Surface(
                modifier = Modifier
                    .size(28.dp)
                    .expressiveClickable {
                        clipboardManager.setText(AnnotatedString(message.content))
                        copied = true
                    },
                shape = CircleShape,
                color = if (copied) semanticColors.diffAddedBackground else MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(
                    1.dp,
                    if (copied) semanticColors.diffAdded.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                )
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (copied) Icons.Default.Done else Icons.Default.ContentCopy,
                        contentDescription = "Copy message",
                        modifier = Modifier.size(14.dp),
                        tint = if (copied) semanticColors.diffAdded else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantImageGallery(images: List<ChatAttachment>) {
    var previewAttachment by remember { mutableStateOf<ChatAttachment?>(null) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        images.forEach { attachment ->
            AssistantImageCard(
                attachment = attachment,
                onClick = { previewAttachment = attachment }
            )
        }
    }

    previewAttachment?.let { selected ->
        ImagePreviewDialog(
            attachment = selected,
            onDismiss = { previewAttachment = null }
        )
    }
}

@Composable
private fun AssistantImageCard(
    attachment: ChatAttachment,
    onClick: () -> Unit
) {
    val fileExists = remember(attachment.localFilePath) {
        !attachment.localFilePath.isNullOrBlank() && File(attachment.localFilePath!!).exists()
    }
    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, attachment.localFilePath) {
        val path = attachment.localFilePath
        value = if (!path.isNullOrBlank()) {
            withContext(Dispatchers.IO) {
                runCatching {
                    com.koda.dev.feature.chat.decodeSampledBitmap(File(path), maxDimensionPx = 1024)
                }.getOrNull()
            }
        } else null
    }

    val shape = RoundedCornerShape(14.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .expressiveClickable(enabled = fileExists, onClick = onClick),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (bitmap != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = bitmap!!.asImageBitmap(),
                        contentDescription = attachment.textContent ?: attachment.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 320.dp)
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Image,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (fileExists) "Loading ${attachment.name}..." else "Image unavailable: ${attachment.name}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (bitmap != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    ) {
                        val caption = attachment.textContent
                        Text(
                            text = if (!caption.isNullOrBlank()) caption else attachment.name,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!caption.isNullOrBlank()) {
                            Text(
                                text = attachment.name,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Text(
                        text = formatAttachmentBytes(attachment.sizeBytes),
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
