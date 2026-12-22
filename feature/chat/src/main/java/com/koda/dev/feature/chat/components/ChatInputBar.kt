package com.koda.dev.feature.chat.components

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koda.dev.core.agent.ContextUsageState
import com.koda.dev.core.ai.stt.SttState
import com.koda.dev.core.model.AttachmentType
import com.koda.dev.core.model.ChatAttachment
import com.koda.dev.core.model.ProviderConfig
import com.koda.dev.core.ui.material.FloatingSurface
import com.koda.dev.core.ui.material.expressiveClickable
import com.koda.dev.core.ui.theme.LocalKodaSemanticColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Floating bottom prompt capsule styled with Material 3 Expressive tonal chrome:
 * - Multi-line prompt field with placeholder: "Ask anything..."
 * - Bottom strip with:
 *   - "+" options button (Goal mode, file/image attachments)
 *   - Model selector chip: Opens registered AI providers from settings
 *   - Circular Context Usage meter gauge
 *   - Action button (Send / Steer / Stop)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatInputBar(
    inputText: String,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    isStreaming: Boolean,
    hasProject: Boolean,
    projectName: String,
    modelName: String,
    availableProviders: List<ProviderConfig> = emptyList(),
    activeProvider: ProviderConfig? = null,
    onSelectProvider: ((String) -> Unit)? = null,
    onSelectGoal: () -> Unit = {},
    pendingAttachments: List<ChatAttachment> = emptyList(),
    onRemoveAttachment: (String) -> Unit = {},
    onAttachFile: () -> Unit = {},
    onAttachImage: () -> Unit = {},
    onSteer: (() -> Unit)? = null,
    contextUsage: ContextUsageState = ContextUsageState(),
    onCompact: () -> Unit = {},
    onOpenDetails: () -> Unit = {},
    ramFreePercent: Int? = null,
    ramRisk: com.koda.dev.core.model.LmkRisk = com.koda.dev.core.model.LmkRisk.LOW,
    onRamClick: () -> Unit = {},
    sttState: SttState = SttState.Idle,
    onStartVoice: (() -> Unit)? = null,
    onStopVoice: (() -> Unit)? = null,
    onCancelVoice: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var showOptionsSheet by remember { mutableStateOf(false) }
    var showProviderSheet by remember { mutableStateOf(false) }

    if (showOptionsSheet) {
        ChatActionOptionsSheet(
            onDismiss = { showOptionsSheet = false },
            onSelectGoal = {
                onSelectGoal()
                showOptionsSheet = false
            },
            onAttachFile = onAttachFile,
            onAttachImage = onAttachImage
        )
    }

    if (showProviderSheet) {
        ProviderSelectorSheet(
            providers = availableProviders,
            activeProviderId = activeProvider?.id,
            onSelectProvider = { providerId ->
                onSelectProvider?.invoke(providerId)
            },
            onDismiss = { showProviderSheet = false }
        )
    }

    val capsuleShape = RoundedCornerShape(24.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .imePadding()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Goal Mode active pill if user typed /goal
            AnimatedVisibility(
                visible = inputText.trimStart().startsWith("/goal", ignoreCase = true),
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Surface(
                    modifier = Modifier.padding(bottom = 6.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "🎯 Goal Mode Active",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp
                            ),
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        IconButton(
                            onClick = {
                                val stripped = inputText.trimStart()
                                    .removePrefix("/goal")
                                    .removePrefix("/Goal")
                                    .removePrefix("/GOAL")
                                    .trimStart()
                                onInputChange(stripped)
                            },
                            modifier = Modifier.size(16.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Remove Goal Mode",
                                modifier = Modifier.size(12.dp),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }

            // Main Floating Composer Capsule
            FloatingSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = capsuleShape,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (ramFreePercent != null) {
                        RamTopLipGauge(
                            freePercent = ramFreePercent,
                            risk = ramRisk,
                            onClick = onRamClick
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                top = if (ramFreePercent != null) 4.dp else 8.dp,
                                bottom = 6.dp,
                                start = 12.dp,
                                end = 12.dp
                            )
                    ) {
                    if (pendingAttachments.isNotEmpty()) {
                        PendingAttachmentsRow(
                            attachments = pendingAttachments,
                            onRemove = onRemoveAttachment,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }

                    // Top Multi-line Prompt Input Area
                    val listeningPartial = (sttState as? SttState.Listening)?.partialText.orEmpty()
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 28.dp, max = 140.dp)
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        if (listeningPartial.isNotBlank()) {
                            Text(
                                text = if (inputText.isBlank()) listeningPartial else "$inputText $listeningPartial",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 14.5.sp,
                                    lineHeight = 20.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
                            )
                        } else {
                            if (inputText.isEmpty()) {
                                Text(
                                    text = when {
                                        sttState is SttState.LoadingModel -> "Loading Moonshine model..."
                                        sttState is SttState.Listening -> "Listening..."
                                        isStreaming -> "Steer agent or guide run..."
                                        hasProject -> "Ask anything..."
                                        else -> "Open a project to chat..."
                                    },
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = 14.5.sp,
                                        lineHeight = 20.sp
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            BasicTextField(
                                value = inputText,
                                onValueChange = onInputChange,
                                textStyle = TextStyle(
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 14.5.sp,
                                    lineHeight = 20.sp
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    Spacer(modifier = Modifier.size(6.dp))

                    // Bottom Capsule Controls Strip (swaps to compact recording strip while dictating)
                    if (sttState is SttState.Listening || sttState is SttState.LoadingModel) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (sttState is SttState.LoadingModel) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "Loading offline model...",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    val sec = (sttState as SttState.Listening).elapsedSec
                                    val formatted = "%d:%02d".format(sec / 60, sec % 60)
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.error)
                                    )
                                    Text(
                                        text = "Listening · $formatted",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilledTonalIconButton(
                                    onClick = { onCancelVoice?.invoke() },
                                    modifier = Modifier.size(36.dp),
                                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Cancel voice input",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                if (sttState is SttState.Listening) {
                                    FilledIconButton(
                                        onClick = { onStopVoice?.invoke() },
                                        modifier = Modifier.size(40.dp),
                                        colors = IconButtonDefaults.filledIconButtonColors(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        )
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = "Stop voice input",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        // Left items: "+" Button and Model Chip.
                        // Weighted as an overflow guard so this side yields space instead
                        // of pushing the right-hand context/send group off the capsule edge.
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledTonalIconButton(
                                onClick = { showOptionsSheet = true },
                                modifier = Modifier.size(36.dp),
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    contentColor = MaterialTheme.colorScheme.onSurface
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = "Options and tools",
                                    modifier = Modifier.size(19.dp)
                                )
                            }

                            val displayModel = remember(activeProvider, modelName) {
                                activeProvider?.name?.ifBlank { activeProvider.model }
                                    ?: modelName.ifBlank { "Choose AI" }
                            }

                            Surface(
                                modifier = Modifier.weight(1f, fill = false)
                                    .expressiveClickable { showProviderSheet = true },
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = displayModel,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Icon(
                                        imageVector = Icons.Default.KeyboardArrowDown,
                                        contentDescription = "Switch model",
                                        modifier = Modifier.size(13.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        // Right items: Circular Context Meter Gauge & Action Button.
                        // (The RAM chip lives above the capsule now — see below — so it
                        // never competes for horizontal space in this strip.)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            ContextWindowButton(
                                contextUsage = contextUsage,
                                onCompact = onCompact,
                                onOpenDetails = onOpenDetails
                            )

                            val hasDraftContent = inputText.isNotBlank() || pendingAttachments.isNotEmpty()
                            if (onStartVoice != null && !isStreaming && hasDraftContent) {
                                IconButton(
                                    onClick = onStartVoice,
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Mic,
                                        contentDescription = "Voice input",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            if (isStreaming) {
                                if (inputText.isNotBlank()) {
                                    FilledIconButton(
                                        onClick = { onSteer?.invoke() ?: onSend() },
                                        modifier = Modifier.size(40.dp),
                                        colors = IconButtonDefaults.filledIconButtonColors(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        )
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.Send,
                                            contentDescription = "Steer agent",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                } else {
                                    FilledIconButton(
                                        onClick = onCancel,
                                        modifier = Modifier.size(40.dp),
                                        colors = IconButtonDefaults.filledIconButtonColors(
                                            containerColor = MaterialTheme.colorScheme.error,
                                            contentColor = MaterialTheme.colorScheme.onError
                                        )
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Stop,
                                            contentDescription = "Stop generation",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            } else if (onStartVoice != null && !hasDraftContent) {
                                FilledTonalIconButton(
                                    onClick = onStartVoice,
                                    modifier = Modifier.size(40.dp),
                                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Mic,
                                        contentDescription = "Voice input",
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            } else {
                                val isEnabled = hasDraftContent && hasProject
                                FilledIconButton(
                                    onClick = onSend,
                                    enabled = isEnabled,
                                    modifier = Modifier.size(40.dp),
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary,
                                        disabledContainerColor = MaterialTheme.colorScheme.surfaceBright,
                                        disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                        contentDescription = "Send message",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                    }
                }
                }
            }
        }
    }
}

/**
 * Sleek hairline RAM gauge integrated along the top lip of the floating composer capsule.
 * Stays unobtrusive at healthy RAM levels and reveals a compact `RAM X%` label inline
 * when memory pressure rises (`MEDIUM` / `HIGH`), avoiding any floating overlap above the bar.
 */
@Composable
private fun RamTopLipGauge(
    freePercent: Int,
    risk: com.koda.dev.core.model.LmkRisk,
    onClick: () -> Unit
) {
    val clamped = freePercent.coerceIn(0, 100)
    val animatedFraction by animateFloatAsState(
        targetValue = clamped / 100f,
        label = "ram_top_lip_fraction"
    )
    val isElevatedRisk = risk != com.koda.dev.core.model.LmkRisk.LOW
    val barColor = when (risk) {
        com.koda.dev.core.model.LmkRisk.HIGH -> MaterialTheme.colorScheme.error
        com.koda.dev.core.model.LmkRisk.MODERATE -> MaterialTheme.colorScheme.tertiary
        com.koda.dev.core.model.LmkRisk.LOW -> Color(0xFF3FB950).copy(alpha = 0.65f)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 18.dp, end = 18.dp, top = 7.dp, bottom = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(2.5.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(animatedFraction.coerceAtLeast(0.03f))
                    .clip(CircleShape)
                    .background(barColor)
            )
        }

        AnimatedVisibility(
            visible = isElevatedRisk,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Text(
                text = "RAM $clamped%",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = barColor
            )
        }
    }
}

@Composable
private fun PendingAttachmentsRow(
    attachments: List<ChatAttachment>,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(attachments, key = { it.id }, contentType = { "attachment" }) { attachment ->
            PendingAttachmentChip(
                attachment = attachment,
                onRemove = { onRemove(attachment.id) }
            )
        }
    }
}

@Composable
private fun PendingAttachmentChip(
    attachment: ChatAttachment,
    onRemove: () -> Unit
) {
    val chipShape = RoundedCornerShape(12.dp)
    val thumbBitmap by produceState<android.graphics.Bitmap?>(initialValue = null, attachment.localFilePath) {
        value = if (attachment.type == AttachmentType.IMAGE && !attachment.localFilePath.isNullOrBlank()) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val f = File(attachment.localFilePath!!)
                    com.koda.dev.feature.chat.decodeSampledBitmap(f)
                }.getOrNull()
            }
        } else null
    }

    Surface(
        shape = chipShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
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
                    modifier = Modifier.size(16.dp)
                )
            }

            Column(modifier = Modifier.width(120.dp)) {
                Text(
                    text = attachment.name,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = buildString {
                    append(formatAttachmentBytes(attachment.sizeBytes))
                    if (attachment.isTruncated) append(" · truncated")
                }
                Text(
                    text = meta,
                    fontSize = 9.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }

            Surface(
                modifier = Modifier
                    .size(18.dp)
                    .expressiveClickable(onClick = onRemove),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainer
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Remove attachment",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(11.dp)
                    )
                }
            }
        }
    }
}

internal fun formatAttachmentBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(java.util.Locale.US, "%.1f KB", kb)
    return String.format(java.util.Locale.US, "%.1f MB", kb / 1024.0)
}
