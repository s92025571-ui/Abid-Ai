package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class OrbVisualMode {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING
}

@Composable
fun AbidAiOrb(
    mode: OrbVisualMode,
    audioLevel: Float = 0f,
    modifier: Modifier = Modifier
) {
    val primaryBlue = MaterialTheme.colorScheme.primary
    val secondaryPurple = MaterialTheme.colorScheme.secondary
    val tertiaryCyan = MaterialTheme.colorScheme.tertiary

    val transition = rememberInfiniteTransition(label = "abid_orb_transition")

    val rotationAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (mode) {
                    OrbVisualMode.THINKING -> 2200
                    OrbVisualMode.SPEAKING -> 3400
                    OrbVisualMode.LISTENING -> 4200
                    OrbVisualMode.IDLE -> 8000
                },
                easing = LinearEasing
            )
        ),
        label = "orb_rotation"
    )

    val pulsePhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (mode) {
                    OrbVisualMode.THINKING -> 900
                    OrbVisualMode.SPEAKING -> 1100
                    OrbVisualMode.LISTENING -> 1200
                    OrbVisualMode.IDLE -> 2600
                },
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_pulse"
    )

    val rippleProgress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orb_ripple"
    )

    val normalizedAudio = (audioLevel / 12f).coerceIn(0f, 1f)
    val animatedAudioScale by animateFloatAsState(
        targetValue = if (mode == OrbVisualMode.LISTENING) 1f + (normalizedAudio * 0.24f) else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 400f),
        label = "audio_scale"
    )

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val minDim = size.minDimension
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = minDim * 0.28f * animatedAudioScale * (0.96f + 0.06f * pulsePhase)

            // 1. Ambient cosmic outer aura
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryBlue.copy(alpha = if (mode == OrbVisualMode.IDLE) 0.28f else 0.45f),
                        secondaryPurple.copy(alpha = 0.22f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = minDim * 0.52f
                ),
                radius = minDim * 0.52f,
                center = center
            )

            // 2. Active voice or thinking ripples
            if (mode == OrbVisualMode.LISTENING || mode == OrbVisualMode.SPEAKING) {
                for (i in 0..1) {
                    val phase = (rippleProgress + i * 0.5f) % 1f
                    val ringRadius = baseRadius + (minDim * 0.22f * phase)
                    val ringAlpha = (1f - phase) * 0.45f
                    val ringColor = if (mode == OrbVisualMode.LISTENING) tertiaryCyan else secondaryPurple
                    drawCircle(
                        color = ringColor.copy(alpha = ringAlpha),
                        radius = ringRadius,
                        center = center,
                        style = Stroke(width = minDim * 0.015f)
                    )
                }
            }

            // 3. Rotating plasma energy arcs
            rotate(degrees = rotationAngle, pivot = center) {
                val arcRadius = baseRadius * 1.18f
                drawCircle(
                    brush = Brush.sweepGradient(
                        colors = listOf(
                            tertiaryCyan.copy(alpha = 0.85f),
                            primaryBlue.copy(alpha = 0.7f),
                            secondaryPurple.copy(alpha = 0.9f),
                            Color.Transparent,
                            tertiaryCyan.copy(alpha = 0.85f)
                        ),
                        center = center
                    ),
                    radius = arcRadius,
                    center = center,
                    style = Stroke(width = minDim * 0.028f, cap = StrokeCap.Round)
                )
            }

            // Counter-rotating inner orbital ring
            rotate(degrees = -rotationAngle * 1.4f, pivot = center) {
                val innerArcRadius = baseRadius * 1.04f
                drawCircle(
                    brush = Brush.sweepGradient(
                        colors = listOf(
                            Color.Transparent,
                            secondaryPurple.copy(alpha = 0.75f),
                            tertiaryCyan.copy(alpha = 0.8f),
                            Color.Transparent
                        ),
                        center = center
                    ),
                    radius = innerArcRadius,
                    center = center,
                    style = Stroke(width = minDim * 0.016f, cap = StrokeCap.Round)
                )
            }

            // 4. Core luminous plasma sphere
            val highlightOffset = Offset(
                x = center.x - baseRadius * 0.25f * cos(rotationAngle * PI / 180.0).toFloat(),
                y = center.y - baseRadius * 0.25f * sin(rotationAngle * PI / 180.0).toFloat()
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.88f),
                        tertiaryCyan.copy(alpha = 0.92f),
                        primaryBlue,
                        secondaryPurple,
                        secondaryPurple.copy(alpha = 0.85f)
                    ),
                    center = highlightOffset,
                    radius = baseRadius * 1.35f
                ),
                radius = baseRadius,
                center = center
            )

            // 5. Crisp glass rim highlight
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.55f),
                        Color.Transparent,
                        secondaryPurple.copy(alpha = 0.45f)
                    )
                ),
                radius = baseRadius,
                center = center,
                style = Stroke(width = minDim * 0.01f)
            )
        }
    }
}
