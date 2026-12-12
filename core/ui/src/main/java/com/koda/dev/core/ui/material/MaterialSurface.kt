package com.koda.dev.core.ui.material

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Floating chrome container for Material 3: a plain official Material 3
 * [Surface] with a tonal container color, hairline [borderColor] outline
 * and elevation shadow. No backdrop capture and no blur — stock Material 3
 * top/navigation bars are solid tonal surfaces, and the previous custom
 * backdrop-slice drawing produced a visible band artifact across the bars
 * on device.
 */
@Composable
fun FloatingSurface(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.large,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor: Color = contentColorFor(containerColor),
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
    borderWidth: Dp = 1.dp,
    shadowElevation: Dp = 6.dp,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        shadowElevation = shadowElevation,
        border = if (borderWidth > 0.dp && borderColor.alpha > 0f) {
            BorderStroke(borderWidth, borderColor)
        } else {
            null
        },
        content = content
    )
}

/**
 * Tactile Material 3 Expressive press scale driven by [MaterialTheme.motionScheme].
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Modifier.expressivePress(
    interactionSource: MutableInteractionSource,
    targetScale: Float = 0.97f,
    enabled: Boolean = true
): Modifier {
    if (!enabled) return this
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) targetScale else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "expressive_press_scale"
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Material 3 clickable modifier combining standard Material ripple indication with
 * [Modifier.expressivePress] motion.
 */
@Composable
fun Modifier.expressiveClickable(
    enabled: Boolean = true,
    targetScale: Float = 0.97f,
    role: Role? = null,
    onClick: () -> Unit
): Modifier {
    val interactionSource = remember { MutableInteractionSource() }
    return this
        .expressivePress(interactionSource = interactionSource, targetScale = targetScale, enabled = enabled)
        .clickable(
            interactionSource = interactionSource,
            indication = androidx.compose.material3.ripple(),
            enabled = enabled,
            role = role,
            onClick = onClick
        )
}

/**
 * Vertical clearance (in dp, excluding system navigationBar insets) occupied by the floating
 * bottom navigation bar when visible on top-level tabs.
 */
val LocalFloatingNavBarClearance = compositionLocalOf { 0.dp }
