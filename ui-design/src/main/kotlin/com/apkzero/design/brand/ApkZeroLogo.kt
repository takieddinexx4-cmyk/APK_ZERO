package com.apkzero.design.brand

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.apkzero.design.theme.ElectricViolet
import com.apkzero.design.theme.IceBlue

/**
 * Original Shield + Zero Prism vector emblem for APK ZERO.
 */
@Composable
fun ApkZeroLogo(
    modifier: Modifier = Modifier,
    size: Dp = 88.dp,
    animated: Boolean = false
) {
    val infinite = rememberInfiniteTransition(label = "logo_glow")
    val angle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 6000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring_rotation"
    )

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val cx = w / 2f
        val cy = h / 2f

        if (animated) {
            rotate(angle, pivot = Offset(cx, cy)) {
                drawCircle(
                    brush = Brush.sweepGradient(listOf(IceBlue, ElectricViolet, IceBlue.copy(alpha = 0.1f), IceBlue)),
                    radius = w * 0.48f,
                    style = Stroke(width = w * 0.03f, cap = StrokeCap.Round)
                )
            }
        }

        // Outer Hexagonal Shield
        val shield = Path().apply {
            moveTo(cx, h * 0.10f)
            lineTo(w * 0.84f, h * 0.25f)
            lineTo(w * 0.80f, h * 0.64f)
            lineTo(cx, h * 0.90f)
            lineTo(w * 0.20f, h * 0.64f)
            lineTo(w * 0.16f, h * 0.25f)
            close()
        }

        drawPath(
            path = shield,
            brush = Brush.linearGradient(
                colors = listOf(IceBlue.copy(alpha = 0.22f), ElectricViolet.copy(alpha = 0.28f)),
                start = Offset(0f, 0f),
                end = Offset(w, h)
            )
        )
        drawPath(
            path = shield,
            brush = Brush.linearGradient(listOf(IceBlue, ElectricViolet)),
            style = Stroke(width = w * 0.045f, cap = StrokeCap.Round)
        )

        // Inner Zero / Prism Ring with diagonal slash
        drawCircle(
            brush = Brush.linearGradient(listOf(IceBlue, ElectricViolet)),
            radius = w * 0.19f,
            center = Offset(cx, cy * 1.02f),
            style = Stroke(width = w * 0.055f)
        )
        drawLine(
            brush = Brush.linearGradient(listOf(IceBlue, ElectricViolet)),
            start = Offset(cx - w * 0.14f, cy * 1.02f + w * 0.14f),
            end = Offset(cx + w * 0.14f, cy * 1.02f - w * 0.14f),
            strokeWidth = w * 0.045f,
            cap = StrokeCap.Round
        )
    }
}
