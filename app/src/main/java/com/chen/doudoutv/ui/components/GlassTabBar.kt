package com.chen.doudoutv.ui.components

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.chen.doudoutv.ui.theme.AppColors
import com.chen.doudoutv.ui.theme.LocalAuroraBackdrop
import com.chen.doudoutv.ui.theme.Motion

internal enum class PhoneEffect(val label: String, val radius: Dp) {
    CLASSIC("经典", 10.dp), FROST("毛玻璃", 24.dp), LIQUID("液态玻璃", 2.dp)
}

internal val LocalEffect = compositionLocalOf { PhoneEffect.CLASSIC }
internal val LocalPickEffect = compositionLocalOf<(PhoneEffect) -> Unit> { {} }

/** 极光背景（背景氛围）开关：与材质档位相互独立 */
internal val LocalAuroraOn = compositionLocalOf { false }
internal val LocalPickAurora = compositionLocalOf<(Boolean) -> Unit> { {} }

@Composable
internal fun PhoneAppearance(content: @Composable () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("phone_appearance", 0) }
    var current by remember(prefs) {
        val saved = prefs.getString("effect", null)
        mutableStateOf(PhoneEffect.entries.find { it.name == saved } ?: PhoneEffect.CLASSIC)
    }
    var aurora by remember(prefs) { mutableStateOf(prefs.getBoolean("aurora", false)) }
    val pick: (PhoneEffect) -> Unit = { effect ->
        prefs.edit().putString("effect", effect.name).apply()
        current = effect
    }
    val pickAurora: (Boolean) -> Unit = { on ->
        prefs.edit().putBoolean("aurora", on).apply()
        aurora = on
    }
    CompositionLocalProvider(
        LocalEffect provides current,
        LocalPickEffect provides pick,
        LocalAuroraOn provides aurora,
        LocalPickAurora provides pickAurora,
        LocalAuroraBackdrop provides aurora,
        content = content
    )
}

internal fun Modifier.phoneGlass(shape: Shape, classic: Modifier = Modifier,
    dark: Boolean = false, dense: Boolean = false): Modifier = composed {
    val effect = LocalEffect.current
    if (effect == PhoneEffect.CLASSIC) return@composed classic
    val liquid = effect == PhoneEffect.LIQUID
    // dark=true 是压在图片上的浮层（Hero / 海报）：底色保持深色蒙版，不跟暗色界面的抬亮面板走。
    val onImage = dark
    val light = AppColors.lightOn()
    val lightBase = light && !onImage
    // 三档材质语言刻意拉开：
    // - 毛玻璃：厚雾面。底色是偏冷的乳白/灰白，高不透明度 + 大半径模糊 + 柔和漫射高光；
    // - 液态玻璃：清透。底色很透，保留清晰背景 + 干净的白色顶光/底光，不叠彩色折射；
    // - 经典档不进入这里（直接返回调用方给的实底 modifier）。
    val base = when {
        onImage -> if (liquid) Color(0xFF0E0F14) else Color(0xFF2E3038)
        lightBase -> if (liquid) Color.White else Color(0xFFFDFDF8)
        else -> if (liquid) Color(0xFF1B1E28) else Color(0xFF3A3C43)
    }
    val alpha = when {
        onImage -> if (dense) (if (liquid) 0.50f else 0.72f) else if (liquid) 0.28f else 0.50f
        lightBase -> if (dense) (if (liquid) 0.58f else 0.84f) else if (liquid) 0.22f else 0.62f
        else -> if (dense) (if (liquid) 0.60f else 0.80f) else if (liquid) 0.24f else 0.64f
    }
    // 高光分档：液态玻璃给清晰的白色顶光与底部反光，毛玻璃保持柔和漫射。
    val sheenTop = when {
        onImage -> if (liquid) 0.42f else 0.16f
        lightBase -> if (liquid) 0.46f else 0.22f
        else -> if (liquid) 0.22f else 0.12f
    }
    val sheenBottom = when {
        onImage -> if (liquid) 0.14f else 0.05f
        lightBase -> if (liquid) 0.18f else 0.08f
        else -> if (liquid) 0.08f else 0.04f
    }
    // 浅色米纸底上白描边几乎不可见：浅色改压黑发丝边；
    // 液态玻璃用干净的白顶光 + 暗底边勾出玻璃厚度，不加彩色折光。
    val edge = when {
        onImage -> if (liquid) Brush.verticalGradient(listOf(Color.White.copy(0.88f),
            Color.White.copy(0.10f), Color.White.copy(0.22f)))
            else Brush.verticalGradient(listOf(Color.White.copy(0.38f), Color.White.copy(0.08f)))
        lightBase -> if (liquid) Brush.verticalGradient(listOf(Color.White.copy(0.95f),
            Color.White.copy(0.18f), Color.Black.copy(0.10f)))
            else Brush.verticalGradient(listOf(Color.Black.copy(0.10f), Color.Black.copy(0.03f)))
        else -> if (liquid) Brush.verticalGradient(listOf(Color.White.copy(0.60f),
            Color.White.copy(0.14f), Color.White.copy(0.22f)))
            else Brush.verticalGradient(listOf(Color.White.copy(0.24f), Color.White.copy(0.06f)))
    }
    val sheen = if (liquid) {
        // 液态：亮带集中在顶部 18%，中间留大片通透区，底边再回一点反光
        Brush.verticalGradient(
            colorStops = arrayOf(
                0f to Color.White.copy(sheenTop),
                0.08f to Color.White.copy(sheenTop * 0.34f),
                0.18f to Color.Transparent,
                0.78f to Color.Transparent,
                1f to Color.White.copy(sheenBottom)
            )
        )
    } else {
        Brush.verticalGradient(listOf(Color.White.copy(sheenTop),
            Color.Transparent, Color.White.copy(sheenBottom)))
    }
    var m = Modifier.clip(shape)
        .background(base.copy(alpha))
        .background(sheen)
    m = m.border(if (liquid) 1.2.dp else 1.dp, edge, shape)
    if (lightBase) {
        // 浅色玻璃在米纸上缺一点落影会显得「飘」：底边补一条发丝暗线，与 CardMaterial 微影同语言。
        m = m.drawWithContent {
            drawContent()
            val h = 1.dp.toPx()
            drawRect(
                Color.Black.copy(alpha = if (liquid) 0.04f else 0.06f),
                topLeft = Offset(0f, size.height - h),
                size = Size(size.width, h)
            )
        }
    }
    m
}

/**
 * 非经典档下给 M3 组件（FilterChip 等）自绘 Surface 用的玻璃底色。
 *
 * 不能直接把 [phoneGlass] 挂在 FilterChip 的 modifier 上：M3 Surface 会先包一层
 * 48dp 最小触控区，再画 32dp 的视觉 Surface；外挂绘制修饰符落在触控区外层，
 * 玻璃底会画成 48dp、比选中态(32dp)高一截（选中即「变矮」的来源）。
 * 颜色交给 chip 自己的 Surface 画，尺寸就和选中态一致。
 */
@Composable
internal fun glassChipContainer(dark: Boolean = false): Color {
    val effect = LocalEffect.current
    if (effect == PhoneEffect.CLASSIC) return Color.Unspecified
    val liquid = effect == PhoneEffect.LIQUID
    val light = !dark && AppColors.lightOn()
    val base = when {
        dark -> if (liquid) Color(0xFF0E0F14) else Color(0xFF2E3038)
        light -> if (liquid) Color.White else Color(0xFFFDFDF8)
        else -> if (liquid) Color(0xFF1B1E28) else Color(0xFF3A3C43)
    }
    val alpha = when {
        dark -> if (liquid) 0.30f else 0.60f
        light -> if (liquid) 0.30f else 0.74f
        else -> if (liquid) 0.32f else 0.68f
    }
    return base.copy(alpha = alpha)
}

/** 配合 [glassChipContainer] 的 1dp 描边色 */
@Composable
internal fun glassChipBorder(): Color {
    val liquid = LocalEffect.current == PhoneEffect.LIQUID
    return if (AppColors.lightOn()) {
        // 浅色底上白描边看不见，改用压黑发丝边把 chip 轮廓勾出来
        if (liquid) Color.Black.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.08f)
    } else {
        if (liquid) Color.White.copy(alpha = 0.36f) else Color.White.copy(alpha = 0.12f)
    }
}

/** 玻璃底栏的一格：图标 + 文字 */
data class GlassTabItem(val label: String, val icon: ImageVector)

// 形状全是静态常量：RoundedCornerShape 不依赖任何状态，提到组合外后，
// 重组（切 tab、选中态翻转）不再重建形状对象
private val BarShape = RoundedCornerShape(17.dp)
private val CellShape = RoundedCornerShape(13.dp)
private val FabShape = RoundedCornerShape(17.dp)
/** 圆形按钮统一口径：视觉 38×38dp，触控热区外扩到 48×48dp */
private val CircularBtnSize = 38.dp
private val CircularTouchSize = 48.dp
private val CircularShape = RoundedCornerShape(percent = 50)

// 滚动内容需避让底栏高度 50dp 与底部留白 24dp。
val GlassBarClearance: Dp = 74.dp

/** 记一个坐标：绘制时现读，不进重组 */
private class MutableOffset {
    var value: Offset = Offset.Zero
}

/**
 * 页面背景抓取器：底栏靠它拿到「自己脚下那块内容」去做真模糊。
 *
 * Android 没有系统级的 backdrop blur —— Modifier.blur 模糊的是节点自己，看不见下层。
 * 要做到「透过底栏看到下面被模糊的内容」，只能先把页面内容离屏录一份，
 * 再从这份里取底栏脚下那一条去做高斯。
 *
 * 录的不是整屏而是页面底部一条（[stripHeight]）：整屏离屏纹理在 1440×3200 上
 * 一次就是十几 MB，而且每帧都要重新光栅化；只录底栏脚下够用的一条约 2MB。
 */
class GlassBackdrop internal constructor(internal val layer: GraphicsLayer) {
    /** 抓取节点在根坐标里的位置 */
    internal var originInRoot: Offset = Offset.Zero

    /** 抓取条顶边在抓取节点内的 y（px） */
    internal var stripTop: Float = 0f
}

@Composable
fun rememberGlassBackdrop(): GlassBackdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) {
        GlassBackdrop(layer).also { it.layer.clip = true }
    }
}

/**
 * 抓取：把节点内容录进 [backdrop] 的离屏图层，只留页面底部 [stripHeight] 那一条。
 *
 * 录的时候把内容整体上移一条的高度，于是这一层的原点正好落在页面底部那条的顶边上；
 * 底栏再按根坐标差值平移画它，就正好取到自己脚下那截内容。
 */
fun Modifier.glassBackdropCapture(
    backdrop: GlassBackdrop,
    stripHeight: Dp = 160.dp
): Modifier = drawWithContent {
    val pageH = size.height
    val stripPx = stripHeight.toPx().coerceAtMost(pageH)
    if (stripPx >= 1f && size.width >= 1f) {
        val stripTop = pageH - stripPx
        backdrop.stripTop = stripTop
        backdrop.layer.record(IntSize(size.width.toInt(), stripPx.toInt())) {
            translate(top = -stripTop) {
                this@drawWithContent.drawContent()
            }
        }
    }
    drawContent()
}

/**
 * 一块玻璃面板：底栏和独立的玻璃按钮共用这一套材质。
 *
 * 经典档是纯实底面板（不模糊、不半透）；毛玻璃/液态玻璃档材质分层（自下而上）：
 *   ① 栏脚下方的内容，离屏录下来模糊后垫底 —— Android 没有系统级 backdrop blur，
 *     Modifier.blur 模糊的是节点自己，看不见下层，所以只能自己录一份再取；
 *   ② [phoneGlass] 按档位铺底色、高光与描边；
 *   ③ 内容。
 *
 * 手机端保留真模糊的决策：离屏录制只取页面底部 160dp 一条（≈2MB 纹理），录制在
 * draw 阶段完成（[glassBackdropCapture] 的 drawWithContent / ① 层的 drawBehind），
 * 全程不读组合状态 → 内容静止时这一层既不重组也不重绘；滚动时每帧的重录+高斯
 * 都走 RenderEffect 硬件路径（API 31+），GPU 成本可控。这是手机端「性能好也把
 * 质感做足」的核心取舍点，blur 不降级。TV 端由 isTelevision 分支规避：弱 GPU 上
 * 常驻元素的每帧 RenderEffect 是帧预算杀手，TV 布局根本不组合本组件
 * （TvSharedComponents 走实底栏），两端的画质档位由入口分岔而不是组件内降级。
 * API < 31 的旧设备在 [GlassSurface] 内回落半透明底色（blur 修饰符本身空操作）。
 */
@Composable
private fun GlassSurface(
    shape: RoundedCornerShape,
    backdrop: GlassBackdrop?,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    // Modifier.blur 只在 Android 12（API 31）以上真正生效，低版本上它是个空操作：
    // 那时会把底下的内容原样（不模糊）切一块出来贴在栏里，比不透明底还难看，
    // 所以低版本直接退回半透明底色。
    val blurUsable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    // 面板自己在根坐标里的位置：抓取层按这个差值平移，才对得上面板脚下的内容
    val selfRoot = remember { MutableOffset() }

    Box(
        modifier
            .onGloballyPositioned { selfRoot.value = it.positionInRoot() }
            .clip(shape)
    ) {
        val effect = LocalEffect.current
        if (effect == PhoneEffect.CLASSIC) {
            // 经典档 = 纯实底：不抓背景、不模糊、不叠半透蒙版
            Box(Modifier.fillMaxSize().background(AppColors.Surface))
            Box(Modifier.fillMaxSize().border(1.dp, AppColors.Hairline, shape))
            content()
            return@Box
        }
        // ① 面板脚下的内容：抓来模糊后垫底。抓不到（或系统不支持模糊）就退回半透明底色
        if (backdrop != null && blurUsable) {
            Box(
                Modifier
                    .fillMaxSize()
                    .blur(effect.radius)
                    .drawBehind {
                        val dx = backdrop.originInRoot.x - selfRoot.value.x
                        val dy = backdrop.originInRoot.y + backdrop.stripTop - selfRoot.value.y
                        translate(dx, dy) { drawLayer(backdrop.layer) }
                    }
            )
        } else {
            Box(Modifier.fillMaxSize().background(AppColors.GlassBase.copy(alpha = 0.62f)))
        }

        Box(Modifier.fillMaxSize().phoneGlass(shape))
        content()
    }
}

/**
 * 玻璃图标按钮：和底栏同一块材质，只是换成独立的一小块（圆角方块）。
 *
 * 单独用是因为它不属于「标签栏」：底栏切的是页面，这个按钮是动作。
 */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    /** 页面背景抓取器；传 null 就退回半透明底色（没有模糊） */
    backdrop: GlassBackdrop? = null,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    iconSize: Dp = 19.dp
) {
    val brand = AppColors.Brand
    val brandInk = AppColors.BrandInk
    GlassSurface(
        shape = FabShape,
        backdrop = backdrop,
        modifier = modifier
            .size(50.dp)
            .clickable(interactionSource = null, indication = null) { onClick() }
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (selected) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(brand.copy(alpha = 0.14f))
                )
            }
            Icon(
                icon,
                contentDescription = contentDescription,
                // 未选中用白（半透），选中用主题色 —— 与底栏完全一致
                tint = if (selected) brandInk else AppColors.TextPrimary.copy(alpha = 0.78f),
                modifier = Modifier.size(if (selected) 22.dp else iconSize)
            )
        }
    }
}

/**
 * 圆形玻璃图标按钮（顶栏工具栏、分类筛选按钮共用）。
 *
 * 非经典档沿用 [phoneGlass] 对应材质；经典档是纯实底圆按钮，不叠半透和扫光。
 * 换成正圆形 + 不带真 backdrop blur（顶栏背景不固定，没法像底栏那样预抓）。
 * 视觉 38×38dp，外层点击热区扩到 48×48dp，视觉尺寸不变。
 *
 * [onImage] 为 true 时压在 Hero 彩色轮播图上，经典档用深色实底保证白图标可读；
 * 非经典档走对应玻璃材质。
 *
 * [iconTint] 外部传入——压图场景（Hero 轮播图）需按背景取前景色（通常白/浅色），
 * 贴底场景默认 TextPrimary@78% 就合适。
 *
 * [enabled]=false 时整个按钮降透明度，点击不响应，常用于扫描/加载态把图标换成转圈。
 */
@Composable
fun CircularGlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    iconSize: Dp = 18.dp,
    /** 图标的颜色：压图场景传 Hero 前景色，贴底场景不传即用默认 */
    iconTint: Color? = null,
    /** true = 压在彩色图片上（Hero 轮播图）；false = 贴在纯色页面底 */
    onImage: Boolean = true
) {
    val brand = AppColors.Brand
    val brandInk = AppColors.BrandInk
    val brandSoft = AppColors.BrandSoft
    val classicBg = if (onImage) Color(0xFF1B1B1D) else AppColors.SurfaceHi
    val classicEdge = if (onImage) Color.White.copy(alpha = 0.24f) else AppColors.Hairline
    val tint = when {
        !enabled -> AppColors.TextTertiary
        selected -> if (onImage) brandSoft else brandInk
        iconTint != null -> iconTint
        else -> AppColors.TextPrimary.copy(alpha = 0.78f)
    }
    Box(
        modifier
            .size(CircularTouchSize)
            .clickable(
                enabled = enabled,
                interactionSource = null,
                indication = null
            ) { onClick() }
            .then(
                if (!enabled) Modifier.graphicsLayer { alpha = 0.5f } else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .size(CircularBtnSize)
                .clip(CircularShape)
                .phoneGlass(CircularShape, Modifier
                    .background(classicBg)
                    .border(1.dp, classicEdge, CircularShape), dark = onImage),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(CircularShape)
                        .background(brand.copy(alpha = 0.14f))
                )
            }
            Icon(
                icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(iconSize)
            )
        }
    }
}

/**
 * 手机端底部标签栏：悬浮液态玻璃条，替代 Material NavigationBar（通栏 52dp 切屏底）。
 * 50dp、离底 24dp、只留图标；底色是页面底部的离屏模糊（Android 无系统级 backdrop blur，
 * [GlassBackdrop] 把页面录进离屏层，底栏取自己脚下那条套 BlurEffect 画），透出滚动内容。
 * 高度刻意压死：再高会挡首页最后一行海报，还得让开系统手势区，可用只有 40dp 出头。
 */
@Composable
fun GlassTabBar(
    items: List<GlassTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    /** 页面背景抓取器；传 null 就退回半透明底色（没有模糊） */
    backdrop: GlassBackdrop? = null,
    modifier: Modifier = Modifier
) {
    val brand = AppColors.Brand
    val brandInk = AppColors.BrandInk


    GlassSurface(
        shape = BarShape,
        backdrop = backdrop,
        modifier = modifier.height(50.dp)
    ) {
        // ⑤ 三格
        Row(
            Modifier.fillMaxSize().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEachIndexed { index, item ->
                val selected = index == selectedIndex
                val lift by animateFloatAsState(
                    targetValue = if (selected) 1f else 0f,
                    animationSpec = tween(Motion.BASE, easing = Motion.Ease),
                    label = "tabLift"
                )
                val tint by animateColorAsState(
                    targetValue = if (selected) brandInk else AppColors.TextPrimary.copy(alpha = 0.78f),
                    animationSpec = tween(Motion.BASE, easing = Motion.Ease),
                    label = "tabTint"
                )
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        // 去掉水波纹（与全局一致）：底衬缩进后，整格大的水波纹会在它
                        // 四周露出一圈半透明矩形闪现；选中底衬移到本格就是反馈，不要水波纹。
                        .clickable(interactionSource = null, indication = null) { onSelect(index) },
                    contentAlignment = Alignment.Center
                ) {
                    // 选中态整体轻微上浮并放大，底衬渐显；切换 tab 时带过渡动画
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                translationY = -2.5.dp.toPx() * lift
                                val scale = 1f + 0.03f * lift
                                scaleX = scale
                                scaleY = scale
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .padding(vertical = 5.dp)
                                .graphicsLayer { alpha = lift }
                                .clip(CellShape)
                                .background(brand.copy(alpha = 0.14f))
                                .border(1.dp, brand.copy(alpha = 0.22f), CellShape)
                        )
                        Icon(
                            item.icon,
                            contentDescription = item.label,
                            // 未选中用白（半透），不用主题里的 TextTertiary ——
                            // 那是给纯色页面上的正文用的，压在玻璃上几乎看不见
                            tint = tint,
                            // 选中格放大一点：没有文字做区分，只能靠图标本身
                            modifier = Modifier.size((19f + 3f * lift).dp)
                        )
                    }
                }
            }
        }
    }
}
