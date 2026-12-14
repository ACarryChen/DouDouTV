package com.chen.doudoutv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.chen.doudoutv.ui.theme.AppColors
import com.chen.doudoutv.ui.theme.Radius

/**
 * 全局卡片材质（②微抬 + ③顶光 混搭）。
 *
 * 卡片原来是一整块 Surface(#131313) 实色、零描边，落在 Bg(#080808) 上只差 11/255，
 * 近黑里这点色差读不出来，于是糊成「贴着底的黑块」。这里不换色板、不动 Bg/Surface 基线，
 * 只把卡片这一层抬起来并勾边，全部由既有 L1/L2/L3 令牌推导：
 *   · 底：一道竖向渐层，上缘抬到 L2/L3 之间、下缘沉回 L1 附近 ——
 *     平均明度≈SurfaceHi（②的「微抬」），上亮下暗模拟顶光（③的「质感」）；
 *     下缘刻意压回 L1 附近，卡内原本用 SurfaceHi 的统计行/徽章仍比卡面亮，不会糊在一起。
 *   · 边：1dp 发丝描边，上缘略亮、下缘压暗，和 [ButtonMaterial] 内高光同一套
 *     「这块料被顶光照过」的逻辑 —— 材质感真正的来源就在这一条。
 *
 * 静止卡只给描边不给投影：一屏多卡各挂一层投影就是多个 graphicsLayer，
 * 弱盒子滚动帧时间吃不消（和 Lift 注释里海报卡不给投影是同一类取舍）。
 */
object CardMaterial {
    /**
     * 卡面三段渐层（「纸感高级化」P0）：上缘受光抬一档（L2→L3 之间）→
     * 中段沉回 L1 稳定住 → 下缘向黑微沉。
     * 下缘比中段更暗，「上亮下暗」的受光逻辑从两端夹住卡面，纸感更立体；
     * 下缘仍低于 SurfaceHi，卡内原本用 SurfaceHi 的统计行/徽章依旧比卡面亮，不会糊在一起。
     * 浅色下缘微沉 8%（米纸上暗沉可读）、暗色 5%（近黑上暗沉几乎不可见，靠发丝线）。
     */
    val stops: List<Color>
        get() = listOf(
            lerp(AppColors.SurfaceHi, AppColors.SurfaceRaise, 0.40f),
            AppColors.Surface,
            lerp(AppColors.Surface, Color.Black, if (AppColors.lightOn()) 0.08f else 0.05f)
        )

    /**
     * 双色发丝描边，**必须按颜色模式分档**——这是第一版"质感无提升"的根因：
     * 白系发丝只对暗色卡面可见，浅色米纸底（#F0F0EA）上白上叠白增益≈0。
     *   · 浅色：翻黑系——上缘黑 12%（受光阴影）→ 下缘黑 4%，纸张边缘暗线可读；
     *   · 暗色：白系——上缘白 26% → 下缘白 2%，顶光勾边可读。
     * 与 [Edge.Hairline]「勾边跟着底色亮度走」是同一原则。
     */
    val edge: Brush
        get() = if (AppColors.lightOn()) Brush.verticalGradient(
            listOf(Color.Black.copy(alpha = 0.12f), Color.Black.copy(alpha = 0.04f))
        ) else Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.26f), Color.White.copy(alpha = 0.02f))
        )

    /**
     * 镜面反光 sheen（「纸感高级化」P0）：122° 斜向顶光，白 18% 起步、22% 处衰减到 7%、
     * 44% 处归零。sheen 画在海报图上（图片内容多样），白反光双模式通用；
     * 第一版 14% 太轻，真机上被明亮海报吞掉，提到 18%。
     * 纯绘制层、零 graphicsLayer，弱设备无帧时间成本。
     */
    val sheen: Brush = Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.18f),
        0.22f to Color.White.copy(alpha = 0.07f),
        0.44f to Color.Transparent,
        start = Offset(0f, 0f),
        end = Offset(430f, 350f)
    )

    /** 底边内侧微影线宽（「环境影」的最廉价近似，见 [appCardSurface]） */
    internal val MicroShadowHeight = 1.dp

    /** 底边微影强度：浅色黑 10%（纸页落影可读）；暗色 0（白发丝线已足够，黑线叠不出） */
    val microShadowAlpha: Float
        get() = if (AppColors.lightOn()) 0.10f else 0f
}

/**
 * 给容器卡套上全局卡片材质：三段渐层底 + 按模式分档的发丝边 + 底边微影。
 * 形状由调用方传（设置卡 [Radius.Md] / 来源卡 [Radius.Lg]），先 clip 再铺底勾边，
 * 内容画在材质之上。配 Material3 Card 用时把 containerColor 设成透明，让这层渐层透出来。
 *
 * 微影体系说明：设计稿的「0.5~2px 环境影」不用 graphicsLayer/shadow 实现（一屏多卡
 * 各挂一层投影就是多个渲染层，弱盒子滚动帧时间吃不消——静止卡不给投影是既有取舍），
 * 改成在 clip 之内画一条 1dp 底边线：视觉上等效「卡片底部落了点影」，
 * 走 draw 阶段零额外渲染层。alpha 取 [CardMaterial.microShadowAlpha]（浅色才有，暗色为 0 跳过）。
 */
fun Modifier.appCardSurface(shape: Shape = Radius.Md): Modifier = this
    .clip(shape)
    .background(Brush.verticalGradient(CardMaterial.stops))
    .border(1.dp, CardMaterial.edge, shape)
    .drawWithContent {
        drawContent()
        val alpha = CardMaterial.microShadowAlpha
        if (alpha > 0f) {
            val h = CardMaterial.MicroShadowHeight.toPx()
            drawRect(
                Color.Black.copy(alpha = alpha),
                topLeft = Offset(0f, size.height - h),
                size = Size(size.width, h)
            )
        }
    }

/**
 * TV 容器卡材质（①抬亮 slab + 亮描边，叠 ②品牌侧条）。
 *
 * 不照搬手机 [CardMaterial]：手机那套 8% 发丝边 + 十几级渐变是给手臂距离看的，
 * 电视隔三米低于可辨阈值，搬过去等于没改。TV 要的是「三米外读得出这是一张卡」：
 *   · 底：竖向渐层抬得比手机更亮、更平（下缘也抬到 L1/L2 之间），整块 slab 明显浮于 Bg；
 *   · 边：白 22%→14%，两端都压在可辨阈值之上（手机只 16%→6%），仍保留顶光勾边那套逻辑；
 *   · 侧条：左缘 4dp 品牌色，把分组标题那套品牌识别延伸进卡片，换色板整组跟着换。
 * 焦点态白边 + 放大是 TV 遥控器落点语言，不动；侧条是恒定识别元素、不是焦点指示。
 * 静止卡只给描边不给投影（同手机取舍，弱盒子滚动帧时间吃不消）。
 */
object TvCardMaterial {
    /** 卡面渐层：比手机更亮更平，下缘抬到 L1/L2 之间，三米外整块读得出 */
    val stops: List<Color>
        get() = listOf(
            lerp(AppColors.SurfaceHi, AppColors.SurfaceRaise, 0.40f),
            lerp(AppColors.Surface, AppColors.SurfaceHi, 0.25f)
        )

    /** 亮描边：两端都高于可辨阈值，上缘略亮保留顶光感 */
    val edge: Brush = Brush.verticalGradient(
        listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.14f))
    )

    /** 左缘品牌侧条宽度 */
    val rail = 4.dp
}

/**
 * 给 TV 容器卡套材质：抬亮渐层底 + 亮描边 + 左缘品牌侧条。
 *
 * [focused] 时描边换纯白（焦点落点）；宽度由 [borderWidth] 定死，来源卡传 2dp，
 * 让聚焦/失焦内容区不跳（原来用透明 2dp 占位是同一目的）。
 * 侧条画在内容之下、clip 之内，跟着圆角收左缘；卡内留白 ≥12dp，不会被 4dp 侧条压到。
 */
@Composable
fun Modifier.tvCardSurface(
    shape: Shape = Radius.Md,
    focused: Boolean = false,
    borderWidth: Dp = 1.5.dp
): Modifier {
    val brand = AppColors.Brand
    return this
        .clip(shape)
        .background(Brush.verticalGradient(TvCardMaterial.stops))
        .then(
            // 焦点环跟随明暗模式：暗色反白，浅色用压暗的品牌色
            if (focused) Modifier.border(borderWidth, AppColors.FocusRing, shape)
            else Modifier.border(borderWidth, TvCardMaterial.edge, shape)
        )
        .drawWithContent {
            val rail = TvCardMaterial.rail.toPx()
            drawRect(brand, topLeft = Offset.Zero, size = Size(rail, size.height))
            drawContent()
        }
}