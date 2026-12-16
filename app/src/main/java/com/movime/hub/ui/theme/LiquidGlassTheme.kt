package com.movime.hub.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val PitchBlack = Color(0xFF000000)
val GlassCardFill = Color(0x94121216)
val GlassElevatedFill = Color(0xA618181E)
val GlassChipFill = Color(0x9416161C)
val GlassInputFill = Color(0xB8141419)
val GlassNavFill = Color(0xCC0D0D12)
val PureWhite = Color(0xFFFFFFFF)
val SoftWhite = Color(0xFFE5E7EB)
val MutedSlate = Color(0xFF7A808C)
val SecondaryText = Color(0xFFB3B8C2)

// Legacy aliases mapped strictly to Pure Black & White Liquid Glassmorphism
val SpotifyBlack = PitchBlack
val SpotifyGreen = PureWhite
val AmbientEmeraldRadial = Color(0x14FFFFFF)

val SpecularGlassBorderBrush: Brush = Brush.linearGradient(
    colors = listOf(
        Color(0x52FFFFFF),
        Color(0x1FFFFFFF),
        Color(0x10FFFFFF),
        Color(0x38FFFFFF)
    )
)

val SelectedGlassBorderBrush: Brush = Brush.linearGradient(
    colors = listOf(
        Color(0xCCFFFFFF),
        Color(0x66FFFFFF),
        Color(0x99FFFFFF)
    )
)

private val MovimeColorScheme = darkColorScheme(
    primary = PureWhite,
    onPrimary = PitchBlack,
    secondary = SoftWhite,
    onSecondary = PitchBlack,
    background = PitchBlack,
    onBackground = PureWhite,
    surface = Color(0xFF0C0C10),
    onSurface = PureWhite,
    surfaceVariant = Color(0xFF16161C),
    onSurfaceVariant = SecondaryText,
    outline = Color(0x29FFFFFF)
)

@Composable
fun MovimeHubTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MovimeColorScheme,
        content = content
    )
}

fun Modifier.ambientMonochromeBackdrop(): Modifier = this.drawBehind {
    drawRect(color = PitchBlack)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color(0x18FFFFFF),
                Color(0x08FFFFFF),
                Color.Transparent
            ),
            center = Offset(size.width * 0.5f, 0f),
            radius = size.maxDimension * 0.65f
        ),
        center = Offset(size.width * 0.5f, 0f),
        radius = size.maxDimension * 0.65f
    )
}

fun Modifier.ambientEmeraldBackdrop(): Modifier = ambientMonochromeBackdrop()

fun Modifier.liquidGlassSurface(
    shape: Shape = RoundedCornerShape(16.dp),
    fillColor: Color = GlassCardFill,
    isSelected: Boolean = false,
    borderWidth: Dp = 0.85.dp
): Modifier {
    val effectiveFill = if (isSelected) Color(0x26FFFFFF) else fillColor
    val borderBrush = if (isSelected) SelectedGlassBorderBrush else SpecularGlassBorderBrush
    return this
        .clip(shape)
        .background(effectiveFill, shape)
        .border(borderWidth, borderBrush, shape)
}

fun Modifier.emeraldGlassSurface(
    shape: Shape = RoundedCornerShape(16.dp),
    fillColor: Color = GlassChipFill,
    isSelected: Boolean = false
): Modifier = liquidGlassSurface(
    shape = shape,
    fillColor = fillColor,
    isSelected = isSelected
)

/**
 * Fluid spring scale + subtle specular ripple highlight on press.
 */
fun Modifier.liquidGlassTouchFeedback(
    pressedScale: Float = 0.96f
): Modifier = composed {
    var isPressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isPressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "liquid_glass_scale"
    )
    val glowAlpha by animateFloatAsState(
        targetValue = if (isPressed) 0.14f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "liquid_glass_glow"
    )

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .drawBehind {
            if (glowAlpha > 0.005f) {
                drawRect(color = Color.White.copy(alpha = glowAlpha))
            }
        }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    awaitFirstDown(requireUnconsumed = false)
                    isPressed = true
                    waitForUpOrCancellation()
                    isPressed = false
                }
            }
        }
}
