package com.koda.dev.core.ui.material

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/**
 * Holds a captured background [GraphicsLayer] and its window coordinates so floating
 * Material 3 frosted surfaces (top bars, bottom navigation bar, floating composer, sheets)
 * can apply clean Android 17-style Gaussian backdrop blur with tonal surface tinting.
 */
@Stable
class BackdropState {
    var graphicsLayer: GraphicsLayer? = null
    var coordinates: LayoutCoordinates? = null
    var drawVersion by mutableLongStateOf(0L)
}

@Composable
fun rememberBackdropState(): BackdropState {
    val graphicsLayer = rememberGraphicsLayer()
    return remember(graphicsLayer) {
        BackdropState().apply { this.graphicsLayer = graphicsLayer }
    }
}

/**
 * Records the decorated content into [state] so overlaid Material 3 frosted chrome can blur it.
 */
fun Modifier.captureBackdrop(state: BackdropState): Modifier = this
    .onGloballyPositioned { coords ->
        if (coords.isAttached) {
            state.coordinates = coords
        }
    }
    .drawWithContent {
        val layer = state.graphicsLayer
        val w = size.width.toInt()
        val h = size.height.toInt()
        if (layer != null && w > 0 && h > 0) {
            layer.record(IntSize(w, h)) {
                this@drawWithContent.drawContent()
            }
            state.drawVersion++
            drawLayer(layer)
        } else {
            drawContent()
        }
    }

private fun Path.addOutline(outline: Outline) {
    when (outline) {
        is Outline.Rectangle -> addRect(outline.rect)
        is Outline.Rounded -> addRoundRect(outline.roundRect)
        is Outline.Generic -> addPath(outline.path)
    }
}

/**
 * Material 3 frosted surface modifier:
 * - Captures the underlying [backdropState] slice and applies a clean hardware Gaussian blur
 *   (`RenderEffect.createBlurEffect` on API 31+) with no optical lens distortion or chromatic split.
 * - Tints with a Material 3 tonal container color (`surfaceContainerHigh` by default) for legible
 *   contrast and draws a subtle Material 3 `outlineVariant` hairline border.
 */
@Composable
fun Modifier.materialFrostedSurface(
    backdropState: BackdropState?,
    shape: Shape = MaterialTheme.shapes.large,
    blurRadius: Dp = 20.dp,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    blurredAlpha: Float = 0.84f,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
    borderWidth: Dp = 1.dp
): Modifier {
    val localLayer = rememberGraphicsLayer()
    var localCoordinates: LayoutCoordinates? by remember { mutableStateOf(null) }
    val density = LocalDensity.current
    val blurRadiusPx = with(density) { blurRadius.toPx() }

    return this
        .onGloballyPositioned { coords ->
            if (coords.isAttached) {
                localCoordinates = coords
            }
        }
        .drawWithContent {
            backdropState?.drawVersion

            val backdropLayer = backdropState?.graphicsLayer
            val backdropCoords = backdropState?.coordinates
            val currentCoords = localCoordinates

            val outline = shape.createOutline(size, layoutDirection, this)
            val path = Path().apply { addOutline(outline) }

            val w = size.width.toInt()
            val h = size.height.toInt()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                backdropLayer != null &&
                backdropCoords != null &&
                currentCoords != null &&
                currentCoords.isAttached &&
                backdropCoords.isAttached &&
                w > 0 &&
                h > 0 &&
                blurRadiusPx > 0f
            ) {
                val offset = try {
                    backdropCoords.localPositionOf(currentCoords)
                } catch (_: Exception) {
                    currentCoords.positionInWindow() - backdropCoords.positionInWindow()
                }

                localLayer.record(IntSize(w, h)) {
                    withTransform({
                        translate(-offset.x, -offset.y)
                    }) {
                        drawLayer(backdropLayer)
                    }
                }

                localLayer.renderEffect = android.graphics.RenderEffect.createBlurEffect(
                    blurRadiusPx,
                    blurRadiusPx,
                    android.graphics.Shader.TileMode.CLAMP
                ).asComposeRenderEffect()

                clipPath(path) {
                    drawLayer(localLayer)
                    drawPath(path, color = containerColor.copy(alpha = blurredAlpha))
                }
            } else {
                drawPath(path, color = containerColor)
            }

            drawContent()

            if (borderWidth > 0.dp && borderColor.alpha > 0f) {
                drawPath(
                    path = path,
                    color = borderColor,
                    style = Stroke(width = borderWidth.toPx())
                )
            }
        }
}

/**
 * Material 3 frosted surface container that preserves [MaterialTheme] content color propagation,
 * tonal surface semantics, and elevation.
 */
@Composable
fun MaterialFrostedSurface(
    backdropState: BackdropState?,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.large,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor: Color = contentColorFor(containerColor),
    blurredAlpha: Float = 0.84f,
    blurRadius: Dp = 20.dp,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
    borderWidth: Dp = 1.dp,
    shadowElevation: Dp = 6.dp,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier.materialFrostedSurface(
            backdropState = backdropState,
            shape = shape,
            blurRadius = blurRadius,
            containerColor = containerColor,
            blurredAlpha = blurredAlpha,
            borderColor = borderColor,
            borderWidth = borderWidth
        ),
        shape = shape,
        color = Color.Transparent,
        contentColor = contentColor,
        shadowElevation = shadowElevation,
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
