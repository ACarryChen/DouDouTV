package com.chen.doudoutv.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chen.doudoutv.data.tvbox.CatVodResultParser
import com.chen.doudoutv.ui.theme.AppColors
import com.chen.doudoutv.ui.theme.Edge
import com.chen.doudoutv.ui.theme.Radius

/**
 * 手机端分类页筛选（按钮 + 面板分离版，2026-12-14 改版）：
 *
 * 改版前：tab 下方常驻一条筛选条（透出已选条件），点按展开面板、面板顶开网格。
 * 改版后：常驻筛选条移除，分类栏下方默认就是资源网格；筛选入口固定在分类 Tab 行
 * 最右侧（[PhoneFilterButton]，放在 Tab 行的 LazyRow 之外，不随 Tab 内容滚动），
 * 面板显隐由调用方持有状态，经 [PhoneFilterPanel] 展开/收起（分类栏与网格之间）。
 *
 * 组数据两端同源：TVBox 用源站 homeContent 下发的 filters，Emby 用本地聚合（localFilterGroups）。
 * 选中即生效、面板不关；「重置」清空全部维度。选中态 Map<组下标, 值下标>，「全部」= 下标 0 不进 extend。
 */

/**
 * 筛选按钮：固定在分类 Tab 行最右侧，不随 Tab 滚动。
 *
 * 纯图标口径（用户反馈"只显示图标、不要按钮颜色轮廓"）：无背景、无边框，
 * 只有 Tune 图标 + 可选角标（已选筛选维度数），与分类 Tab 文字/图标风格统一。
 *
 * [selectedCount]>0 时右上角挂品牌色角标提示；[expanded] 时图标切品牌色。
 * 视觉仍是 38×38dp 圆形按钮，外层点击热区扩到 48×48dp（Icon 本体 20dp）。
 */
@Composable
internal fun PhoneFilterButton(
    selectedCount: Int,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tint = when {
        expanded -> AppColors.BrandInk
        selectedCount > 0 -> AppColors.BrandInk
        else -> AppColors.TextPrimary.copy(alpha = 0.78f)
    }
    Box(
        modifier = modifier
            .size(48.dp)
            .clickable(interactionSource = null, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
            Icon(
                Icons.Filled.FilterAlt,
                contentDescription = if (expanded) "收起筛选" else "展开筛选",
                tint = tint,
                modifier = Modifier.size(width = 20.dp, height = 26.dp)
            )
            if (selectedCount > 0) {
                // 角标：已选维度数，压在视觉按钮右上象限内部
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 2.dp, end = 2.dp)
                        .size(14.dp)
                        .clip(Radius.Pill)
                        .background(AppColors.Brand),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        selectedCount.coerceAtMost(9).toString(),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.OnBrand,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * 筛选面板：在分类栏下方、资源网格之间展开/收起（垂直顶开网格，与旧版同一行为）。
 *
 * [visible] 由调用方持有（筛选按钮切换），面板用 AnimatedVisibility 平滑展开，
 * 收起时动画对称；分类栏与网格本身的结构不受影响。面板头部点击也可收起（[onCollapse]）。
 */
@Composable
internal fun PhoneFilterPanel(
    visible: Boolean,
    groups: List<CatVodResultParser.FilterGroup>,
    selected: Map<Int, Int>,
    onPick: (groupIdx: Int, valueIdx: Int) -> Unit,
    onReset: () -> Unit,
    onCollapse: () -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut()
    ) {
        Column(
            Modifier
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .fillMaxWidth()
                .clip(Radius.Md)
                // 经典档纯实底；毛玻璃/液态玻璃由 phoneGlass 接管
                .phoneGlass(Radius.Md, Modifier.background(AppColors.Surface)
                    .border(1.dp, Edge.Hairline, Radius.Md), dense = true)
                .padding(horizontal = 14.dp, vertical = 4.dp)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clickable { onCollapse() },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Filled.KeyboardArrowUp,
                    contentDescription = null,
                    tint = AppColors.TextTertiary,
                    modifier = Modifier.height(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "筛选",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppColors.TextPrimary
                )
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier
                        .heightIn(min = 44.dp)
                        .clip(Radius.Pill)
                        .clickable { onReset() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "重置",
                        fontSize = 12.sp,
                        color = AppColors.BrandInk,
                        modifier = Modifier
                            .clip(Radius.Pill)
                            .border(1.dp, AppColors.Brand.copy(alpha = 0.4f), Radius.Pill)
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Edge.Hairline))

            // 组名列宽取最长组名的实测文本宽：写死 34dp 时四字组名会折行
            val textMeasurer = rememberTextMeasurer()
            val labelStyle = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
            val labelWidthPx = remember(groups, textMeasurer) {
                groups.maxOfOrNull { g ->
                    textMeasurer.measure(AnnotatedString(g.name), labelStyle, maxLines = 1).size.width
                } ?: 0
            }
            val labelWidth = with(LocalDensity.current) { labelWidthPx.toDp() }

            groups.forEachIndexed { gi, g ->
                Row(
                    Modifier.fillMaxWidth().padding(top = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        g.name,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = AppColors.TextSecondary,
                        maxLines = 1,
                        modifier = Modifier.width(labelWidth)
                    )
                    Row(
                        Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        g.value.forEachIndexed { vi, v ->
                            val sel = (selected[gi] ?: 0) == vi
                            // 触控层：视觉 pill 不动（内层自绘 ~27dp），点击区垂直撑满 48dp。
                            // 宽度不外扩（随内容走）：相邻 pill 水平仍隔 7dp、组行之间隔 9dp，
                            // 触控目标 ≥48dp 且互不重叠。clip 挂在外层，水波纹保持胶囊形。
                            Box(
                                Modifier
                                    .clip(Radius.Pill)
                                    .heightIn(min = 48.dp)
                                    .clickable {
                                        // 点「全部」（下标 0）即清掉该维度的选中
                                        if (vi == 0) onPick(gi, 0) else onPick(gi, vi)
                                    },
                                // 触控 Box 宽度=内容宽，水平 Center 即原位；垂直居中于 48dp 触控区
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    Modifier
                                        .clip(Radius.Pill)
                                        .background(if (sel) AppColors.Brand else AppColors.SurfaceHi)
                                        .padding(horizontal = 12.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        v.n,
                                        fontSize = 12.sp,
                                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                        // 未选中 TextSecondary：浅色 #6E6E73 对米纸底 ≈4.6:1，
                                        // 12sp 过 WCAG AA 正文 4.5:1
                                        color = if (sel) AppColors.OnBrand else AppColors.TextSecondary,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
