package com.chen.doudoutv.ui.player

import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.chen.doudoutv.R
import com.chen.doudoutv.ui.theme.AppPalette
import androidx.compose.ui.graphics.toArgb
import kotlin.math.roundToInt

/**
 * 播放器控制条胶囊底（doudou_pill_bg）的品牌化。
 *
 * 原 drawable 里焦点/按下态硬编码 #FF4F8CFF，不随六套色板走。View 侧拿不到
 * CompositionLocal，直接读 [AppPalette.current]（全局 mutableStateOf，读取即订阅）；
 * 播放器控制条恒暗底，统一取色板的暗档品牌色 brandDark。
 *
 * 用 StateListDrawable 在代码里复刻原 selector 的三态结构（焦点 / 按下 / 普通），
 * 圆角 17dp、普通态磨砂黑底与 0.5dp 发丝描边等形状参数与原 drawable 完全一致。
 * 换色板在设置页完成，播放器是独立 Activity、每次起播重新走本工具，不需要监听刷新。
 */
object PlayerPillBackground {

    /** 原始 XML 背景的 constantState：遍历时用它识别「这颗 View 的底就是胶囊」 */
    private var templateState: Drawable.ConstantState? = null

    /** 17dp 圆角换算出的像素值，首次使用时按调用方 density 定格 */
    private var radiusPx = 0f

    /** 0.5dp 发丝描边换算出的像素值，至少 1px 保证可见 */
    private var hairlinePx = 1

    /**
     * 给 [root] 子树里所有「底是 doudou_pill_bg」的 View 换成随色板走的品牌底。
     * 在 PlayerView / controller 布局装配完成后调用一次即可。
     */
    fun applyTo(root: View) {
        val template = ContextCompat.getDrawable(root.context, R.drawable.doudou_pill_bg)
            ?: return
        val density = root.resources.displayMetrics.density
        radiusPx = 17f * density
        hairlinePx = (0.5f * density).roundToInt().coerceAtLeast(1)
        if (templateState == null) templateState = template.constantState
        walk(root)
    }

    private fun walk(view: View) {
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) walk(view.getChildAt(i))
        }
        val bg = view.background ?: return
        val template = templateState ?: return
        if (bg.constantState == template) view.background = brandPill()
    }

    private fun brandPill(): StateListDrawable {
        val brand = AppPalette.current.brandDark.toArgb()
        // 按下态原为 #CC（80% 透明度），保持同一透明档只换色相
        val pressed = ColorUtils.setAlphaComponent(brand, (0.8f * 255).roundToInt())
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), solid(brand))
            addState(intArrayOf(android.R.attr.state_pressed), solid(pressed))
            addState(intArrayOf(), frosted())
        }
    }

    /** 焦点 / 按下态：品牌色实底（原为不透明 #FF4F8CFF 同构） */
    private fun solid(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx
        setColor(color)
    }

    /** 普通态：磨砂黑底 + 发丝描边，与原 drawable 的默认分支逐参数一致 */
    private fun frosted(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx
        setColor(0x59000000)
        setStroke(hairlinePx, 0x33FFFFFF)
    }
}