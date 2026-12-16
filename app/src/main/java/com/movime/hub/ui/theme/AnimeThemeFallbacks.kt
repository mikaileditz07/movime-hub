package com.movime.hub.ui.theme

// OPTIONAL: add this file ONLY if AnimePlayerSection.kt reports "Unresolved reference"
// for any of these symbols. Delete whichever ones your theme package already defines,
// otherwise you will get "Conflicting declarations".

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

val AnimeEmerald = Color(0xFF10B981)
val AnimeTextPrimary = Color(0xFFF1F5F4)
val AnimeTextSecondary = Color(0xFFB6C2BE)
val AnimeTextMuted = Color(0xFF7C8A85)
val AnimeBorderSubtle = Color(0x1FFFFFFF)
val GlassChipFill = Color(0x9912251D)

fun Modifier.emeraldGlassSurface(
    shape: Shape,
    fillColor: Color = GlassChipFill,
    borderColor: Color = AnimeEmerald.copy(alpha = 0.28f)
): Modifier = this
    .clip(shape)
    .background(fillColor, shape)
    .border(1.dp, borderColor, shape)

fun Modifier.liquidGlassTouchFeedback(pressedScale: Float = 0.96f): Modifier = composed {
    var pressed by remember { mutableStateOf(false) }
    val s by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = tween(120),
        label = "liquidGlassScale"
    )
    this
        .scale(s)
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                pressed = true
                waitForUpOrCancellation(PointerEventPass.Initial)
                pressed = false
            }
        }
}
