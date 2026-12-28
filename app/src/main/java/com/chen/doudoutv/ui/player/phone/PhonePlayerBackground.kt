package com.chen.doudoutv.ui.player.phone

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import android.view.View
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.chen.doudoutv.R
import com.chen.doudoutv.player.PlaybackNotificationBridge
import com.chen.doudoutv.player.PlaybackNotificationService
import com.chen.doudoutv.ui.theme.AppPalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 设备是否支持画中画（Android 8.0+ 且系统声明了 PiP 特性） */
internal val PhonePlayerActivity.pipSupported: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

internal fun PhonePlayerActivity.updatePipButton() {
    pipView?.visibility = if (pipSupported) View.VISIBLE else View.GONE
}

internal fun PhonePlayerActivity.updateBackgroundPlayButton() {
    val view = bgPlayView ?: return
    view.contentDescription = if (backgroundPlayEnabled) "关闭后台播放" else "后台播放"
    view.setColorFilter(
        if (backgroundPlayEnabled) AppPalette.current.brandDark.toArgb() else android.graphics.Color.WHITE
    )
}

internal fun PhonePlayerActivity.onBackgroundPlayClick() {
    backgroundPlayEnabled = !backgroundPlayEnabled
    updateBackgroundPlayButton()
    if (backgroundPlayEnabled) {
        showToast("已开启后台播放，离开应用后将继续播放")
    } else {
        showToast("已关闭后台播放")
        PlaybackNotificationService.stop(this)
    }
}

/** 播放页退到后台/锁屏：开了后台播放就拉起前台服务继续放；没开就暂停 */
internal fun PhonePlayerActivity.onPlayerBackgrounded() {
    if (isInPictureInPictureMode || isFinishing) return
    // 画中画窗口正在被关掉：页面马上要结束，不要再拉起后台播放通知
    if (pipDismissJob?.isActive == true) return
    if (backgroundPlayEnabled) {
        val p = player ?: return
        val title = titleState.ifBlank { current?.let { displayTitle(it) } ?: "正在播放" }
        ContextCompat.startForegroundService(
            this,
            PlaybackNotificationService.startIntent(this, title, p.isPlaying, current?.id ?: 0L)
        )
    } else {
        player?.pause()
        updatePlayPauseLabel()
    }
}

internal fun PhonePlayerActivity.onPlayerForeground() {
    PlaybackNotificationService.stop(this)
}

/** 通知栏的播放/暂停与停止动作落到当前播放器上 */
internal fun PhonePlayerActivity.installPlaybackNotificationBridge() {
    PlaybackNotificationBridge.onTogglePlay = {
        val p = player
        if (p == null) {
            false
        } else if (p.isPlaying) {
            p.pause()
            false
        } else {
            p.play()
            true
        }
    }
    PlaybackNotificationBridge.onStopPlayback = {
        player?.pause()
    }
}

internal fun PhonePlayerActivity.cleanupBackgroundPlayback() {
    PlaybackNotificationBridge.onTogglePlay = null
    PlaybackNotificationBridge.onStopPlayback = null
    PlaybackNotificationBridge.isActive = false
    PlaybackNotificationService.stop(this)
}

/** 剧集切换 / 播放状态变化时同步通知内容 */
internal fun PhonePlayerActivity.refreshPlaybackNotification() {
    if (!PlaybackNotificationBridge.isActive) return
    PlaybackNotificationService.update(titleState, player?.isPlaying == true)
}

internal fun PhonePlayerActivity.onPipClick() {
    if (!pipSupported) {
        showToast("当前设备不支持画中画", isError = true)
        return
    }
    if (castDevice != null) {
        showToast("投屏中无法使用画中画", isError = true)
        return
    }
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || isInPictureInPictureMode) return
    val ok = runCatching { enterPictureInPictureMode(buildPipParams()) }.getOrDefault(false)
    if (!ok) showToast("进入画中画失败", isError = true)
}

/** 画中画态切换：隐藏/恢复控制条，并按需刷新 PiP 播放/暂停动作 */
internal fun PhonePlayerActivity.onPipModeChanged(inPip: Boolean) {
    finishLongPress()
    if (inPip) {
        pipDismissJob?.cancel()
        playerView?.hideController()
        playerView?.useController = false
        refreshPipActions()
    } else {
        playerView?.useController = true
        enterImmersive()
        playerView?.showController()
        schedulePipDismissCheck()
    }
}

/**
 * 画中画窗口被点关闭时，页面只会从画中画态退出来、停在后台，播放器还在放。
 * 退出画中画后如果页面没回到前台（双击放大才会 onResume），就按「关掉了」处理：
 * 整页结束，播放与通知一并收掉。
 */
private fun PhonePlayerActivity.schedulePipDismissCheck() {
    pipDismissJob?.cancel()
    pipDismissJob = lifecycleScope.launch {
        repeat(2) {
            delay(PIP_DISMISS_CHECK_MS)
            if (shouldCloseAfterPip()) {
                finish()
                return@launch
            }
        }
    }
}

private fun PhonePlayerActivity.shouldCloseAfterPip(): Boolean =
    !isFinishing && !isDestroyed && !isInPictureInPictureMode &&
        !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

internal fun PhonePlayerActivity.refreshPipActions() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !isInPictureInPictureMode) return
    runCatching { setPictureInPictureParams(buildPipParams()) }
}

@RequiresApi(Build.VERSION_CODES.O)
internal fun PhonePlayerActivity.buildPipParams(): PictureInPictureParams {
    val builder = PictureInPictureParams.Builder()
    val videoSize = player?.videoSize
    val vw = videoSize?.width ?: 0
    val vh = videoSize?.height ?: 0
    val ratio = if (vw > 0 && vh > 0) vw.toFloat() / vh.toFloat() else FALLBACK_PIP_RATIO
    // 系统画中画窗口的短边是固定的，只有长边随宽高比变长；把请求比例放宽一点，
    // 窗口整体比视频宽出约 15%，视频仍按原比例居中显示，不会被拉伸。
    val widened = (ratio * PIP_WINDOW_SCALE).coerceIn(MIN_PIP_RATIO, MAX_PIP_RATIO)
    builder.setAspectRatio(Rational((widened * PIP_RATIO_PRECISION).toInt(), PIP_RATIO_PRECISION))
    // Android 12+ 允许用户捏合缩放画中画窗口：开无缝缩放后拖拽/放大不再跳变
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) builder.setSeamlessResizeEnabled(true)
    val playing = player?.isPlaying == true
    val toggleIntent = PendingIntent.getService(
        this,
        10,
        Intent(this, PlaybackNotificationService::class.java)
            .setAction(PlaybackNotificationService.ACTION_TOGGLE_PLAY),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    val action = RemoteAction(
        Icon.createWithResource(this, if (playing) R.drawable.doudou_ic_pause else R.drawable.doudou_ic_play),
        if (playing) "暂停" else "播放",
        if (playing) "暂停播放" else "继续播放",
        toggleIntent
    )
    builder.setActions(listOf(action))
    return builder.build()
}

private const val FALLBACK_PIP_RATIO = 16f / 9f
private const val MIN_PIP_RATIO = 0.42f
private const val MAX_PIP_RATIO = 2.39f

/** 画中画窗口相对视频比例放宽的倍数：窗口比视频宽出约 15% */
private const val PIP_WINDOW_SCALE = 1.15f

/** 比例转 Rational 的分母，保留三位小数 */
private const val PIP_RATIO_PRECISION = 1000

/** 退出画中画后多久检查一次页面有没有回到前台（放大 / 关闭共用同一次退出回调） */
private const val PIP_DISMISS_CHECK_MS = 600L
