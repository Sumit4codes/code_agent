package com.koda.dev.feature.chat.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Collapsible Liquid Glass reasoning block displayed during live streaming (`isLive = true`)
 * and on saved assistant messages that contain model thinking tokens.
 */
@Composable
fun ThinkingProcessCard(
    thinkingText: String,
    isLive: Boolean,
    autoCollapse: Boolean = false,
    blockKey: String = "live",
    modifier: Modifier = Modifier
) {
    val cleanThinking = thinkingText.trim()
    if (cleanThinking.isEmpty()) return

    var isExpanded by rememberSaveable(blockKey) { mutableStateOf(isLive && !autoCollapse) }
    var userToggled by remember(blockKey) { mutableStateOf(false) }

    LaunchedEffect(isLive, autoCollapse) {
        if (!userToggled) {
            isExpanded = isLive && !autoCollapse
        }
    }

    val wordCount = remember(cleanThinking) {
        cleanThinking.split(Regex("""\s+""")).count { it.isNotBlank() }
    }
    val headerLabel = if (isLive && !autoCollapse) {
        "Thinking..."
    } else {
        "Thought process ($wordCount words)"
    }

    val cardShape = RoundedCornerShape(12.dp)
    val scrollState = rememberScrollState()

    LaunchedEffect(cleanThinking, isLive, isExpanded) {
        if (isLive && isExpanded) {
            scrollState.scrollTo(scrollState.maxValue)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(Color(0x1AA371F7))
            .border(
                width = 0.75.dp,
                brush = GlassDesign.liquidGlassBorder(topSpecularAlpha = 0.42f, dispersionAlpha = 0.16f),
                shape = cardShape
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    userToggled = true
                    isExpanded = !isExpanded
                }
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            if (isLive && !autoCollapse) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 1.6.dp,
                    color = Color(0xFFD2A8FF)
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Psychology,
                    contentDescription = null,
                    tint = Color(0xFFD2A8FF),
                    modifier = Modifier.size(14.dp)
                )
            }

            Text(
                text = headerLabel,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = Color(0xFFD2A8FF),
                modifier = Modifier.weight(1f)
            )

            Icon(
                imageVector = if (isExpanded) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = if (isExpanded) "Collapse thought process" else "Expand thought process",
                tint = Color(0xFFA371F7),
                modifier = Modifier.size(16.dp)
            )
        }

        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0x280B0E14))
                    .heightIn(max = if (isLive) 200.dp else 320.dp)
                    .verticalScroll(scrollState)
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                SelectionContainer {
                    Text(
                        text = cleanThinking,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            fontStyle = FontStyle.Italic
                        ),
                        color = Color(0xFFB1BAC4)
                    )
                }
            }
        }
    }
}
