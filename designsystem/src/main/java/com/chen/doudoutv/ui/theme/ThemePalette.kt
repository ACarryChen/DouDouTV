package com.chen.doudoutv.ui.theme

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.chen.doudoutv.core.Prefs

/** 品牌色按明暗模式分档，持久化 id 保持不变。 */
data class ThemePalette(
    val id: String,
    val label: String,
    val brand: Color,
    val brandSoft: Color,
    val brandDark: Color = brandSoft,
    val brandContainerDark: Color = brand
) {
    fun brandFor(light: Boolean): Color = if (light) brand else brandDark

    fun brandContainerFor(light: Boolean): Color = if (light) brandSoft else brandContainerDark
}

/**
 * 六套色板，第 0 套是默认态；id 是持久化键，不能随显示名修改。
 * brandDark 是暗色主色：比原色提亮并压一点饱和度，保证暗底上不糊成「水色」，
 * 同时亮度仍在黑字可读区间；暗色弱强调文字由它向白派生（见 AppColors.BrandSoft）。
 */
val ThemePalettes: List<ThemePalette> = listOf(
    // graphite 是历史键，显示名虽为 NF红也不能改 id。
    ThemePalette("graphite", "NF红", Color(0xFFD93D44), Color(0xFFDE7A7F), Color(0xFFE8535A)),
    ThemePalette("celadon", "青 瓷", Color(0xFF1CA193), Color(0xFF2FD0BF), Color(0xFF2BB5A7)),
    ThemePalette("copper", "赤 铜", Color(0xFFBF834D), Color(0xFFCCA582), Color(0xFFC88E58)),
    ThemePalette("rouge", "胭 脂", Color(0xFFD66F90), Color(0xFFE1A6B9), Color(0xFFDE7B99)),
    ThemePalette("bamboo", "Plex橙", Color(0xFFDF813A), Color(0xFFE2A679), Color(0xFFE68A45)),
    ThemePalette(
        id = "violet",
        label = "紫罗兰",
        brand = Color(0xFF745586),
        brandSoft = Color(0xFFEADDF0),
        brandDark = Color(0xFFC4AAD8),
        brandContainerDark = Color(0xFF5B3D6D)
    )
)

val DefaultPalette: ThemePalette = ThemePalettes.first()

/** 认不出来的 id（改过名、旧版本残留）一律回落默认色板，不崩也不空白 */
fun paletteFor(id: String): ThemePalette =
    ThemePalettes.firstOrNull { it.id == id } ?: DefaultPalette

/**
 * 当前生效的色板。
 *
 * 做成全局可观察状态而不是只读 Prefs，是为了「点一下就整屏换色」：
 * Prefs 是 SharedPreferences，读它不会触发重组；把它包进 mutableStateOf，
 * 选择时写一次、界面立刻跟上。冷启动那次读盘放在 object 首次访问时做，
 * 不需要谁再显式调一次 restore。
 */
object AppPalette {

    var current: ThemePalette by mutableStateOf(paletteFor(Prefs.themeId))
        private set

    fun select(id: String) {
        Prefs.themeId = id
        current = paletteFor(id)
    }
}

/**
 * 供 [AppColors] 的 composable getter 读取。
 *
 * 必须是 compositionLocalOf 而不是 static 版本：static 的读取点不会订阅值变化，
 * 换色板时深处那些「入参没变、可以被 skip」的子组件会拿着旧颜色留在屏幕上。
 * 这里要的就是每个读点各自订阅、精确失效，代价只是一次颜色状态的追踪。
 */
val LocalPalette = compositionLocalOf { DefaultPalette }

/**
 * 当前界面是不是十英尺形态。
 *
 * 背景光晕按它分档：电视的可视内容带更窄（首页 Hero 吃掉大半屏高），
 * 光晕要更足才看得见；手机屏幕小、光晕占比高，反而要收一档别抢文字。
 */
val LocalTvMode = compositionLocalOf { false }
