package com.chen.doudoutv.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chen.doudoutv.core.AppIcon
import com.chen.doudoutv.core.Prefs
import com.chen.doudoutv.ui.theme.LocalPalette
import com.chen.doudoutv.ui.theme.LocalTvMode
import kotlin.math.PI
import kotlin.math.sin

/**
 * 冷启动开屏动画（手机 / TV 共用）——「字标收拢」。
 *
 * 白底 + 字标「DouDouTV」，第一个 D 换成当前桌面图标；2 秒内文字向左收进图标，
 * 图标放大居中、外扩一圈品牌色光环，最后约 160ms 整体淡出，露出已加载好的首页。
 * 底层 App 全程正常组合，首页数据与图片在动画期间并行加载。
 */
private const val SPLASH_TOTAL_MS = 2000
private val SplashBg = Color(0xFFFFFFFF)
private val SplashInk = Color(0xFF161619)
private val SplashIconShape = RoundedCornerShape(percent = 24)

private fun smooth(start: Float, end: Float, t: Float): Float {
    val x = ((t - start) / (end - start)).coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

private fun mix(a: Float, b: Float, f: Float): Float = a + (b - a) * f

@Composable
fun SplashOverlay(
    modifier: Modifier = Modifier,
    onFinished: () -> Unit
) {
    val tv = LocalTvMode.current
    // 白底恒亮：取浅色档品牌色，不跟应用当前深浅模式翻面（暗色档浅色在纯白上发灰）
    val brand = LocalPalette.current.brand
    val iconRes = remember { AppIcon.from(Prefs.appIcon).previewRes }
    val iconPainter = painterResource(iconRes)
    val density = LocalDensity.current

    val baseIconDp = if (tv) 58.dp else 44.dp
    val fontSp = if (tv) 56.sp else 42.sp
    val baseGapDp = if (tv) 2.dp else 1.dp
    val letterStyle = remember(fontSp) {
        TextStyle(
            fontSize = fontSp,
            fontWeight = FontWeight.Black,
            letterSpacing = (-0.6).sp,
            fontFamily = FontFamily.SansSerif
        )
    }
    val measurer = rememberTextMeasurer()
    val fullLettersWidthPx = remember(measurer, letterStyle) {
        measurer.measure(AnnotatedString("ouDouTV"), letterStyle).size.width.toFloat()
    }
    val baseIconPx = with(density) { baseIconDp.toPx() }
    val dpPx = with(density) { 1.dp.toPx() }

    val progress = remember { Animatable(0f) }
    val latestOnFinished by rememberUpdatedState(onFinished)
    LaunchedEffect(Unit) {
        progress.snapTo(0f)
        progress.animateTo(1f, tween(SPLASH_TOTAL_MS, easing = LinearEasing))
        latestOnFinished()
    }

    BackHandler(enabled = true) {}
    val interaction = remember { MutableInteractionSource() }

    val t = progress.value
    val enter = smooth(0f, 0.18f, t)
    val exit = smooth(0.92f, 1f, t)

    val hold = sin(PI * smooth(0.18f, 0.50f, t)).toFloat()
    val collapse = smooth(0.46f, 0.86f, t)
    val iconScale = 1f + 0.03f * hold + 0.28f * collapse
    val lettersAlpha = 1f - smooth(0.46f, 0.72f, t)
    val lettersVisible = 1f - collapse
    val lettersTxPx = -18f * dpPx * collapse
    val haloAlpha = 0.17f * smooth(0.52f, 0.86f, t) * (1f - 0.4f * exit)
    val haloRadiusPx = baseIconPx * (1.5f + 0.7f * collapse)
    val ring = smooth(0.68f, 0.96f, t)
    val ringAlpha = (1f - ring) * 0.42f

    val iconSizeDp = baseIconDp * iconScale
    val lettersWidthDp = with(density) { (fullLettersWidthPx * lettersVisible).toDp() }
    val lettersFullWidthDp = with(density) { fullLettersWidthPx.toDp() }
    val visibleLettersPx = fullLettersWidthPx * lettersVisible
    val gapPx = with(density) { baseGapDp.toPx() } * lettersVisible
    val gapDp = baseGapDp * lettersVisible
    val iconCenterOffsetPx = -(gapPx + visibleLettersPx) / 2f
    val risePx = 10f * dpPx * (1f - enter)

    Box(
        modifier
            .fillMaxSize()
            .background(SplashBg)
            // 开屏期间吞掉触摸，别让点按穿透到底下已经组合好的首页
            .clickable(interactionSource = interaction, indication = null) {}
            .graphicsLayer {
                alpha = 1f - exit
                val s = 1f + 0.03f * exit
                scaleX = s
                scaleY = s
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f + iconCenterOffsetPx
            val cy = size.height / 2f
            if (haloAlpha > 0.005f && haloRadiusPx > 1f) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(brand.copy(alpha = haloAlpha), Color.Transparent),
                        center = Offset(cx, cy),
                        radius = haloRadiusPx
                    ),
                    radius = haloRadiusPx,
                    center = Offset(cx, cy)
                )
            }
            if (ring > 0f && ringAlpha > 0.005f) {
                drawCircle(
                    color = brand.copy(alpha = ringAlpha),
                    radius = baseIconPx * (0.55f + 1.55f * ring),
                    center = Offset(cx, cy),
                    style = Stroke(width = (1.5f * (1f - ring) + 0.5f) * dpPx)
                )
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.Center)
                .graphicsLayer { translationY = risePx },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(iconSizeDp)
                    .graphicsLayer {
                        alpha = enter
                        val s = mix(0.72f, 1f, enter)
                        scaleX = s
                        scaleY = s
                    }
                    .shadow(
                        elevation = 10.dp,
                        shape = SplashIconShape,
                        ambientColor = Color.Black.copy(alpha = 0.18f),
                        spotColor = Color.Black.copy(alpha = 0.24f)
                    )
                    .clip(SplashIconShape)
            ) {
                Image(
                    painter = iconPainter,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Spacer(Modifier.width(gapDp))
            Box(
                Modifier
                    .width(lettersWidthDp)
                    .clipToBounds()
            ) {
                Text(
                    text = "ouDouTV",
                    style = letterStyle,
                    color = SplashInk,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier
                        .width(lettersFullWidthDp)
                        .graphicsLayer {
                            alpha = enter * lettersAlpha
                            translationX = lettersTxPx
                        }
                )
            }
        }
    }
}
