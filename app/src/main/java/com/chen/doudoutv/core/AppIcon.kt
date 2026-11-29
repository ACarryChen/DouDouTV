package com.chen.doudoutv.core

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import com.chen.doudoutv.R

/**
 * 桌面图标的两个方案。
 *
 * id 直接落 Prefs，改名要跟着改，否则老设备读不到自己选的那套、回落新版。
 */
enum class AppIcon(val id: String, val label: String, @DrawableRes val previewRes: Int) {
    /** 绯色流光（新版，默认） */
    NEW("new", "绯色流光", R.mipmap.ic_launcher),

    /** 星夜灰猫（旧版） */
    OLD("cat", "星夜灰猫", R.mipmap.ic_launcher_cat);

    companion object {
        fun from(id: String?): AppIcon = entries.firstOrNull { it.id == id } ?: NEW
    }
}

/**
 * 桌面图标切换。
 *
 * Android 不允许运行期直接改 application 的 icon，真正能换的是「启动入口」：
 * 清单里两个 activity-alias 各自带一套图标（[ALIAS_NEW] / [ALIAS_OLD]），
 * 运行时用 [PackageManager.setComponentEnabledSetting] 启用其中一套、停用另一套，
 * 桌面上的图标就换了。两个入口必须互斥：都启用的话桌面会出现两个图标。
 *
 * 桌面本身会缓存图标，所以换完要重启应用（有时还得桌面刷新）才看得到新图标，
 * 设置页因此给「重启后生效」的提示。
 */
object AppIconSwitcher {

    /** 新图标的入口 */
    private const val ALIAS_NEW = "com.chen.doudoutv.LauncherNew"

    /** 旧图标的入口 */
    private const val ALIAS_OLD = "com.chen.doudoutv.LauncherCat"

    /** 切到指定图标：启用它的入口、停用另一个入口 */
    fun apply(context: Context, icon: AppIcon) {
        val pkg = context.packageName
        val pm = context.packageManager
        val target = componentOf(pkg, icon)
        val other = componentOf(pkg, if (icon == AppIcon.NEW) AppIcon.OLD else AppIcon.NEW)
        // 先启用目标再停用另一个：反过来的话中间会有一瞬桌面找不到任何入口
        set(pm, target, PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
        set(pm, other, PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
    }

    /**
     * 与系统当前生效的入口对齐。
     *
     * 启停状态由系统保存（跨重启保留），但清数据、装新包后会和 Prefs 里的选择对不上；
     * 启动时对一次，保证「设置页显示的那套」就是「桌面上的那套」。
     */
    fun sync(context: Context, icon: AppIcon) {
        val pkg = context.packageName
        val pm = context.packageManager
        val target = componentOf(pkg, icon)
        val other = componentOf(pkg, if (icon == AppIcon.NEW) AppIcon.OLD else AppIcon.NEW)
        if (isEnabled(pm, target) && !isEnabled(pm, other)) return
        apply(context, icon)
    }

    private fun componentOf(pkg: String, icon: AppIcon): ComponentName =
        ComponentName(pkg, if (icon == AppIcon.NEW) ALIAS_NEW else ALIAS_OLD)

    /**
     * 入口当前是否可用。
     *
     * 优先看运行期启停覆盖（[PackageManager.getComponentEnabledSetting]），
     * 没设过才回落清单里的 enabled —— 新装包时两个 alias 都没被覆盖过。
     */
    private fun isEnabled(pm: PackageManager, component: ComponentName): Boolean {
        val override = runCatching { pm.getComponentEnabledSetting(component) }
            .getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        return when (override) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED -> false
            else -> runCatching { pm.getActivityInfo(component, 0)?.enabled == true }
                .getOrDefault(false)
        }
    }

    private fun set(pm: PackageManager, component: ComponentName, state: Int) {
        // 启停自己包的组件不需要额外权限；失败（有的 ROM 拦）不该拖垮设置页
        runCatching {
            pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
        }
    }
}
