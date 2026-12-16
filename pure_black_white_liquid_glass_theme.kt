package com.movime.hub.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest

val PitchBlack = Color(0xFF000000)
val GlassCardFill = Color(0x94121216)
val GlassElevatedFill = Color(0xD916161C)
val GlassChipFill = Color(0x8818181F)
val GlassInputFill = Color(0x9E14141A)
val PureWhite = Color(0xFFFFFFFF)
val TextSecondary = Color(0xFFB3B8C2)
val TextMuted = Color(0xFF7A808C)

val SpecularGlassBorderBrush: Brush = Brush.linearGradient(
    colors = listOf(
        Color.White.copy(alpha = 0.32f),
        Color.White.copy(alpha = 0.08f),
        Color.White.copy(alpha = 0.22f)
    )
)

val SelectedGlassBorderBrush: Brush = Brush.linearGradient(
    colors = listOf(
        Color.White.copy(alpha = 0.90f),
        Color.White.copy(alpha = 0.45f),
        Color.White.copy(alpha = 0.85f)
    )
)

private val MovimeDarkColorScheme = darkColorScheme(
    primary = PureWhite,
    onPrimary = PitchBlack,
    secondary = Color(0xFFD4D8E0),
    onSecondary = PitchBlack,
    background = PitchBlack,
    onBackground = PureWhite,
    surface = Color(0xFF101014),
    onSurface = PureWhite,
    surfaceVariant = Color(0xFF1A1A22),
    onSurfaceVariant = TextSecondary,
    outline = Color(0x33FFFFFF)
)

@Composable
fun MovimeHubTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MovimeDarkColorScheme,
        content = content
    )
}

/**
 * Pure monochrome liquid-glass surface with frosted translucent fill and specular top-left highlight border.
 */
fun Modifier.liquidGlassSurface(
    shape: Shape,
    fillColor: Color = GlassCardFill,
    isSelected: Boolean = false
): Modifier = this
    .clip(shape)
    .background(if (isSelected) Color(0x2BFFFFFF) else fillColor)
    .border(
        width = if (isSelected) 1.15.dp else 0.75.dp,
        brush = if (isSelected) SelectedGlassBorderBrush else SpecularGlassBorderBrush,
        shape = shape
    )

/**
 * Subtle ambient monochrome radial glow behind pitch-black screens.
 */
fun Modifier.ambientGlassBackdrop(): Modifier = this.drawBehind {
    drawRect(color = PitchBlack)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color.White.copy(alpha = 0.06f), Color.Transparent),
            center = Offset(size.width * 0.18f, size.height * 0.08f),
            radius = size.maxDimension * 0.55f
        ),
        radius = size.maxDimension * 0.55f,
        center = Offset(size.width * 0.18f, size.height * 0.08f)
    )
}

/**
 * Fluid spring-compression touch feedback for liquid-glass cards, pills, and buttons.
 */
fun Modifier.liquidGlassTouchFeedback(pressedScale: Float = 0.965f): Modifier = composed {
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "liquid_glass_scale"
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .pointerInput(Unit) {
            while (true) {
                awaitPointerEventScope {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    waitForUpOrCancellation()
                    pressed = false
                }
            }
        }
}

@Composable
fun rememberOptimizedImageRequest(url: String, maxDecodeSizePx: Int = 480): ImageRequest {
    val ctx = LocalContext.current
    return remember(url, maxDecodeSizePx) {
        ImageRequest.Builder(ctx)
            .data(url)
            .size(maxDecodeSizePx)
            .crossfade(true)
            .build()
    }
}

@Composable
fun OptimizedAsyncImage(
    imageUrl: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    alignment: Alignment = Alignment.Center,
    maxDecodeSizePx: Int = 480
) {
    val req = rememberOptimizedImageRequest(imageUrl, maxDecodeSizePx)
    AsyncImage(
        model = req,
        contentDescription = contentDescription,
        contentScale = contentScale,
        alignment = alignment,
        modifier = modifier
    )
}