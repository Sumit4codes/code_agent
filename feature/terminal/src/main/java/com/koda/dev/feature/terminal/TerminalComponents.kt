package com.koda.dev.feature.terminal

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.hypot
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.tooling.preview.Preview
import com.koda.dev.core.ui.material.expressiveClickable
import com.koda.dev.core.ui.theme.KodaDevTheme

internal val TerminalBg = Color(0xFF000000)
internal val TerminalPrompt = Color(0xFF39D353)

private val QuickTokens = listOf(
    "|", "&&", ";", "-", "--", "/", "~", "$", ":", "'", "\"",
    "sh", "bash", "chmod +x", "apk", "git", "python3", "gcc", "make", "npm", "cargo", "vim", "ls -la", "pwd", "clear"
)

@Composable
internal fun TerminalFontSizeDialog(
    currentFontSizeSp: Int,
    onFontSizeChange: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val dialogShape = MaterialTheme.shapes.extraLarge
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(0.92f),
            shape = dialogShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 12.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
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
                        modifier = Modifier.size(48.dp),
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
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            Icons.Default.Remove,
                            contentDescription = "Decrease font size, currently $currentFontSizeSp sp",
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
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = "Increase font size, currently $currentFontSizeSp sp",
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
                    shape = MaterialTheme.shapes.small,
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
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text("Done")
                    }
                }
            }
        }
    }
}

/**
 * Touch listener for [com.termux.view.TerminalView] that opens the soft keyboard only on a clean tap
 * (within [ViewConfiguration.getScaledTouchSlop]), avoiding accidental keyboard popups during scrolling or pinch-zooming.
 */
internal fun createTerminalTapListener(context: Context): View.OnTouchListener {
    val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    var downX = 0f
    var downY = 0f
    var movedPastSlop = false

    return View.OnTouchListener { v, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                movedPastSlop = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!movedPastSlop && (event.pointerCount > 1 || hypot(event.x - downX, event.y - downY) > touchSlop)) {
                    movedPastSlop = true
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!movedPastSlop && event.pointerCount == 1) {
                    v.isFocusable = true
                    v.isFocusableInTouchMode = true
                    v.requestFocus()
                    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    imm?.showSoftInput(v, 0)
                }
            }
        }
        false
    }
}

@Composable
private fun AccessoryKeycap(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
    shape: Shape? = null,
    content: @Composable () -> Unit
) {
    val keyShape = shape ?: MaterialTheme.shapes.small
    Surface(
        modifier = modifier
            .height(38.dp)
            .clip(keyShape)
            .expressiveClickable(onClick = onClick),
        shape = keyShape,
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
    isBold: Boolean = true,
    contentDescription: String? = null
) {
    AccessoryKeycap(
        onClick = onClick,
        containerColor = containerColor,
        borderColor = borderColor,
        modifier = if (contentDescription != null) {
            modifier.semantics { this.contentDescription = contentDescription }
        } else {
            modifier
        }
    ) {
        Text(
            text = text,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            fontWeight = if (isBold) FontWeight.Bold else FontWeight.Medium,
            color = textColor,
            modifier = Modifier.padding(horizontal = 8.dp)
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
        modifier = modifier.size(width = 35.dp, height = 38.dp)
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
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .focusProperties { canFocus = false },
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        item {
            AccessoryTextKey(
                text = "ESC",
                onClick = { onKeyPress("ESC") },
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                textColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }

        item {
            AccessoryTextKey(
                text = "TAB",
                onClick = { onKeyPress("TAB") },
                textColor = MaterialTheme.colorScheme.onSurface
            )
        }

        item {
            AccessoryTextKey(
                text = "CTRL",
                onClick = { onKeyPress("CTRL") },
                containerColor = if (isControlActive) TerminalPrompt.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surfaceContainerHighest,
                borderColor = if (isControlActive) TerminalPrompt.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                textColor = if (isControlActive) TerminalPrompt else MaterialTheme.colorScheme.onSurface
            )
        }

        item {
            AccessoryTextKey(
                text = "^C",
                onClick = { onKeyPress("CTRL-C") },
                containerColor = MaterialTheme.colorScheme.errorContainer,
                borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.55f),
                textColor = MaterialTheme.colorScheme.onErrorContainer,
                contentDescription = "Ctrl-C interrupt"
            )
        }

        item {
            AccessoryIconKey(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                contentDescription = "Left Arrow",
                onClick = { onKeyPress("LEFT") }
            )
        }

        item {
            AccessoryIconKey(
                imageVector = Icons.Default.KeyboardArrowUp,
                contentDescription = "Up Arrow",
                onClick = { onKeyPress("UP") }
            )
        }

        item {
            AccessoryIconKey(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = "Down Arrow",
                onClick = { onKeyPress("DOWN") }
            )
        }

        item {
            AccessoryIconKey(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Right Arrow",
                onClick = { onKeyPress("RIGHT") }
            )
        }

        items(QuickTokens) { token ->
            AccessoryTextKey(
                text = token,
                onClick = { onKeyPress(token) },
                isBold = false,
                textColor = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Preview(name = "Accessory keyboard bar", showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun AccessoryKeyboardBarPreview() {
    KodaDevTheme {
        AccessoryKeyboardBar(onKeyPress = {}, isControlActive = false)
    }
}
