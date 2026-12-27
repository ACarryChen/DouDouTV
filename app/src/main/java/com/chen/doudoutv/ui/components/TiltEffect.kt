package com.chen.doudoutv.ui.components

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.chen.doudoutv.ui.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 手指按压/滑动时的轻微 3D 倾斜状态，松手用同一缓动回正。 */
internal class TiltState(private val scope: CoroutineScope) {
    var rx by mutableFloatStateOf(0f)
    var ry by mutableFloatStateOf(0f)
    var px by mutableFloatStateOf(0.5f)
    var py by mutableFloatStateOf(0.28f)
    var intensity by mutableFloatStateOf(0f)
    private var active = false
    private var resetJob: Job? = null

    fun move(x: Float, y: Float, width: Float, height: Float) {
        if (width <= 0f || height <= 0f) return
        active = true
        resetJob?.cancel()
        resetJob = null
        val nx = (x / width).coerceIn(0f, 1f)
        val ny = (y / height).coerceIn(0f, 1f)
        px = nx
        py = ny
        rx = (0.5f - ny) * MAX_TILT_DEG * 2f
        ry = (nx - 0.5f) * MAX_TILT_DEG * 2f
        intensity = 1f
    }

    fun release() {
        if (!active) return
        active = false
        if (intensity <= 0f && rx == 0f && ry == 0f) return
        resetJob?.cancel()
        val startRx = rx
        val startRy = ry
        val startIntensity = intensity
        resetJob = scope.launch {
            animate(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = tween(Motion.SLOW, easing = Motion.Ease)
            ) { fraction, _ ->
                val remain = 1f - fraction
                rx = startRx * remain
                ry = startRy * remain
                intensity = startIntensity * remain
            }
            rx = 0f
            ry = 0f
            intensity = 0f
        }
    }

    private companion object {
        const val MAX_TILT_DEG = 5.5f
    }
}

@Composable
internal fun rememberTiltState(): TiltState {
    val scope = rememberCoroutineScope()
    return remember(scope) { TiltState(scope) }
}

/** 只观察不消费触摸事件，避免和 LazyColumn 滚动、Switch/菜单点击抢手势。 */
internal fun Modifier.tiltGesture(state: TiltState): Modifier = pointerInput(state) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            when (event.type) {
                PointerEventType.Press, PointerEventType.Move -> {
                    val change = event.changes.firstOrNull { it.pressed }
                    if (change != null) {
                        val pos = change.position
                        state.move(pos.x, pos.y, size.width.toFloat(), size.height.toFloat())
                    } else if (event.type == PointerEventType.Move) {
                        state.release()
                    }
                }
                PointerEventType.Release, PointerEventType.Exit -> state.release()
                else -> if (event.changes.none { it.pressed }) state.release()
            }
        }
    }
}

/** 跟随触点的高光 + 强调色描边；intensity 为 0 时完全跳过绘制。 */
internal fun DrawScope.drawTiltSheen(
    state: TiltState,
    accent: Color,
    light: Boolean,
    cornerRadius: Dp = 20.dp
) {
    val t = state.intensity
    if (t <= 0.01f) return
    val w = size.width
    val h = size.height
    val base = if (light) accent.copy(alpha = 0.20f * t) else Color.White.copy(alpha = 0.22f * t)
    val mid = if (light) accent.copy(alpha = 0.05f * t) else Color.White.copy(alpha = 0.06f * t)
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(base, mid, Color.Transparent),
            center = Offset(w * state.px, h * state.py),
            radius = maxOf(w, h) * 0.72f
        )
    )
    val stroke = 1.dp.toPx()
    val radius = cornerRadius.toPx()
    drawRoundRect(
        color = accent.copy(alpha = 0.32f * t),
        topLeft = Offset(stroke / 2f, stroke / 2f),
        size = Size(w - stroke, h - stroke),
        cornerRadius = CornerRadius(radius, radius),
        style = Stroke(width = stroke)
    )
}
