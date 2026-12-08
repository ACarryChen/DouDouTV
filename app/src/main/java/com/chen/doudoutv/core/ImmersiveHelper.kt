package com.chen.doudoutv.core

import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Activity 级沉浸式全屏辅助。
 *
 * 直播页 Compose fullscreen 状态变化时调用：
 *   enterImmersive(activity) → 隐藏 status/nav bars、横屏、cutout 延伸
 *   exitImmersive(activity)  → 恢复竖屏、显示 system UI
 *
 * 跟 TvPlayerActivity / PhonePlayerActivity 的 enterImmersive 写法同源。
 */
object ImmersiveHelper {

    private var originalOrientation: Int = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    fun enterImmersive(activity: ComponentActivity, forceLandscape: Boolean = true) {
        originalOrientation = activity.requestedOrientation
        if (forceLandscape) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }

        activity.window.apply {
            WindowCompat.setDecorFitsSystemWindows(this, false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                attributes = attributes.apply {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            // 透明系统栏，让播放器延伸到边缘
            statusBarColor = Color.TRANSPARENT
            navigationBarColor = Color.TRANSPARENT
        }

        val controller = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        // 低版本 fallback
        @Suppress("DEPRECATION")
        activity.window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_FULLSCREEN
    }

    fun exitImmersive(activity: ComponentActivity) {
        // 恢复 enterImmersive 之前保存的方向，而不是硬编码 UNSPECIFIED。
        // 这样 MainActivity 级别的方向策略（尊重系统方向锁定）能正确还原，
        // 而不是无条件改成 UNSPECIFIED 丢失了原始配置。
        activity.requestedOrientation = originalOrientation

        activity.window.apply {
            WindowCompat.setDecorFitsSystemWindows(this, true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                attributes = attributes.apply {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                }
            }
            statusBarColor = 0.toColorInt()
            navigationBarColor = 0.toColorInt()
        }

        val controller = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
        controller.isAppearanceLightStatusBars = true
        controller.isAppearanceLightNavigationBars = true
        controller.show(WindowInsetsCompat.Type.systemBars())

        @Suppress("DEPRECATION")
        activity.window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
    }
}

private fun Int.toColorInt(): Int = this
