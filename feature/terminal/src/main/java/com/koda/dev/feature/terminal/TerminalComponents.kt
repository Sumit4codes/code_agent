package com.koda.dev.feature.terminal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koda.dev.core.ui.material.expressiveClickable

internal val TerminalBg = Color(0xFF0D1117)
internal val TerminalPrompt = Color(0xFF39D353)
internal val TerminalStderr = Color(0xFFF85149)
internal val AccessoryKeyBg = Color(0xFF21262D)
internal val AccessoryKeyContent = Color(0xFFC9D1D9)
internal val EscKeyBg = Color(0xFF1F6FEB)

@Composable
internal fun TerminalFontSizeDialog(
    currentFontSizeSp: Int,
    onFontSizeChange: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val dialogShape = RoundedCornerShape(28.dp)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.92f),
            shape = dialogShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 12.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            modifier = Modifier.size(40.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.FormatSize,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        Column {
                            Text(
                                text = "Terminal Text Size",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Current: $currentFontSizeSp sp",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    FilledTonalIconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(34.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close dialog",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                // Steppers + Slider
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalIconButton(
                        onClick = { if (currentFontSizeSp > 9) onFontSizeChange(currentFontSizeSp - 1) },
                        enabled = currentFontSizeSp > 9,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.Default.Remove,
                            contentDescription = "Decrease",
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Slider(
                        value = currentFontSizeSp.toFloat(),
                        onValueChange = { onFontSizeChange(it.toInt()) },
                        valueRange = 9f..28f,
                        steps = 18,
                        modifier = Modifier.weight(1f)
                    )

                    FilledTonalIconButton(
                        onClick = { if (currentFontSizeSp < 28) onFontSizeChange(currentFontSizeSp + 1) },
                        enabled = currentFontSizeSp < 28,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = "Increase",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // Quick Presets
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        11 to "Compact",
                        14 to "Default",
                        16 to "Medium",
                        18 to "Large",
                        22 to "Huge"
                    ).forEach { (size, label) ->
                        FilterChip(
                            selected = currentFontSizeSp == size,
                            onClick = { onFontSizeChange(size) },
                            label = {
                                Text(
                                    text = "$size sp ($label)",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        )
                    }
                }

                // Live Preview Box
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "$ ls -la",
                            color = TerminalPrompt,
                            fontFamily = FontFamily.Monospace,
                            fontSize = currentFontSizeSp.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "total 24\n-rw-r--r-- 1 user 1024 main.py",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontFamily = FontFamily.Monospace,
                            fontSize = currentFontSizeSp.sp
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Done")
                    }
                }
            }
        }
    }
}

@Composable
private fun AccessoryKeycap(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
    shape: RoundedCornerShape = RoundedCornerShape(10.dp),
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier
            .height(32.dp)
            .clip(shape)
            .expressiveClickable(onClick = onClick),
        shape = shape,
        color = containerColor,
        border = BorderStroke(0.75.dp, borderColor)
    ) {
        Box(contentAlignment = Alignment.Center) {
            content()
        }
    }
}

@Composable
private fun AccessoryTextKey(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    isBold: Boolean = true
) {
    AccessoryKeycap(
        onClick = onClick,
        containerColor = containerColor,
        borderColor = borderColor,
        modifier = modifier
    ) {
        Text(
            text = text,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            fontWeight = if (isBold) FontWeight.Bold else FontWeight.Medium,
            color = textColor,
            modifier = Modifier.padding(horizontal = 10.dp)
        )
    }
}

@Composable
private fun AccessoryIconKey(
    imageVector: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    AccessoryKeycap(
        onClick = onClick,
        modifier = modifier.size(32.dp)
    ) {
        Icon(
            imageVector = imageVector,
            contentDescription = contentDescription,
            tint = iconTint,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
internal fun AccessoryKeyboardBar(
    onKeyPress: (String) -> Unit,
    isControlActive: Boolean,
    modifier: Modifier = Modifier
) {
    val scrollState = rememberScrollState()
    val quickTokens = listOf(
        "|", "&&", ";", "-", "--", "/", "~", "$", ":", "'", "\"",
        "sh", "bash", "chmod +x", "apk", "git", "python3", "gcc", "make", "npm", "cargo", "vim", "ls -la", "pwd", "clear"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState)
            .focusProperties { canFocus = false }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AccessoryTextKey(
            text = "ESC",
            onClick = { onKeyPress("ESC") },
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
            textColor = MaterialTheme.colorScheme.onPrimaryContainer
        )

        AccessoryTextKey(
            text = "TAB",
            onClick = { onKeyPress("TAB") },
            textColor = MaterialTheme.colorScheme.onSurface
        )

        AccessoryTextKey(
            text = "CTRL",
            onClick = { onKeyPress("CTRL") },
            containerColor = if (isControlActive) TerminalPrompt.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surfaceContainerHighest,
            borderColor = if (isControlActive) TerminalPrompt.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
            textColor = if (isControlActive) TerminalPrompt else MaterialTheme.colorScheme.onSurface
        )

        AccessoryTextKey(
            text = "CTRL-C",
            onClick = { onKeyPress("CTRL-C") },
            containerColor = MaterialTheme.colorScheme.errorContainer,
            borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.55f),
            textColor = MaterialTheme.colorScheme.onErrorContainer
        )

        AccessoryIconKey(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
            contentDescription = "Left Arrow",
            onClick = { onKeyPress("LEFT") }
        )

        AccessoryIconKey(
            imageVector = Icons.Default.KeyboardArrowUp,
            contentDescription = "Up Arrow",
            onClick = { onKeyPress("UP") }
        )

        AccessoryIconKey(
            imageVector = Icons.Default.KeyboardArrowDown,
            contentDescription = "Down Arrow",
            onClick = { onKeyPress("DOWN") }
        )

        AccessoryIconKey(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = "Right Arrow",
            onClick = { onKeyPress("RIGHT") }
        )

        quickTokens.forEach { token ->
            AccessoryTextKey(
                text = token,
                onClick = { onKeyPress(token) },
                isBold = false,
                textColor = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
