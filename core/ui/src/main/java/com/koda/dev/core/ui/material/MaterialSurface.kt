package com.koda.dev.core.ui.material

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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Retained for API compatibility with existing call sites.
 *
 * Floating Material 3 chrome (top bars, bottom navigation bar, floating
 * composer, sheets) is now a solid tonal surface — the standard Material 3
 * treatment — instead of a custom backdrop-blur slice. The previous
 * backdrop-capture implementation reframed a recorded [GraphicsLayer] on
 * every frame (a [drawVersion] increment per draw of the captured content,
 * forcing constant invalidation of every frosted surface) and produced a
 * visible horizontal band artifact across the bars on device. Solid tonal
 * surfaces remove that whole class of artifacts and per-frame cost; over
 * the app's near-black scrolling backgrounds the blur was imperceptible
 * anyway.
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
 * No-op compatibility shim: frosted surfaces no longer consume a captured
 * backdrop (see [BackdropState]). Kept so existing call sites
 * (`Modifier.captureBackdrop(state)` on scrolling content) compile and run
 * without changes; it no longer records a layer or invalidates per frame.
 */
fun Modifier.captureBackdrop(state: BackdropState): Modifier = this
    .onGloballyPositioned { coords ->
        if (coords.isAttached) {
            state.coordinates = coords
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
 * Solid Material 3 tonal surface modifier for floating chrome:
 * fills [shape] with [containerColor] and draws a subtle Material 3
 * `outlineVariant` hairline border. [backdropState], [blurRadius] and
 * [blurredAlpha] are retained for call-site compatibility and ignored —
 * see [BackdropState] for why backdrop blur was dropped.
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
    return this.drawWithContent {
        val outline = shape.createOutline(size, layoutDirection, this)
        val path = Path().apply { addOutline(outline) }

        drawPath(path, color = containerColor)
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
 * Material 3 tonal surface container that preserves [MaterialTheme] content color propagation,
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
