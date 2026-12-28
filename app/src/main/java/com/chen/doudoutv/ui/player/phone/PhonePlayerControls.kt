package com.chen.doudoutv.ui.player.phone

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.danmaku.DanmakuConfig
import android.net.Uri
import com.chen.doudoutv.R
import com.chen.doudoutv.core.Prefs
import com.chen.doudoutv.data.format.FormatProbe
import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.model.MediaKind
import com.chen.doudoutv.data.tvbox.TvBoxClient
import com.chen.doudoutv.player.PlaybackController
import com.chen.doudoutv.player.PlaybackEngine
import com.chen.doudoutv.player.PlayerFactory
import com.chen.doudoutv.player.EmbySessionReporter
import com.chen.doudoutv.player.EpisodeQueue
import com.chen.doudoutv.player.PlayUrlResolver
import com.chen.doudoutv.player.ProgressWriter
import com.chen.doudoutv.player.persistPlaybackProgress
import com.fongmi.android.tv.Constant
import com.fongmi.android.tv.player.PlayerManager
import com.fongmi.android.tv.player.engine.PlayerEngine
import com.fongmi.android.tv.player.media.PlaySpec
import com.chen.doudoutv.ui.components.AppButton
import com.chen.doudoutv.ui.components.AppButtonVariant
import com.chen.doudoutv.player.DownloadMeter
import com.chen.doudoutv.player.cast.DlnaClient
import com.chen.doudoutv.player.cast.inferCastMime
import com.chen.doudoutv.player.cast.DlnaDevice
import com.chen.doudoutv.player.cast.LocalCastProxy
import com.chen.doudoutv.ui.components.usesSourceEpisodeName
import com.chen.doudoutv.ui.theme.AppPalette
import androidx.compose.ui.graphics.toArgb
import com.chen.doudoutv.core.fmtIntroMs
import com.chen.doudoutv.ui.player.IntroOutroPolicy
import com.chen.doudoutv.ui.player.PlayerPillBackground
import com.chen.doudoutv.ui.theme.AppColors
import com.chen.doudoutv.ui.theme.DouDouTvTheme
import com.chen.doudoutv.ui.theme.Radius
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs


internal val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

/** 横向滑动拖动进度：滑过整屏对应的时长倍数（越小越不灵敏） */
private const val SEEK_SPAN_RATIO = 0.4f

/**
 * 手势分发：
 *   · 横向滑动 → 快进/快退（滑过整屏 ≈ 0.4 倍时长）
 *   · 左边缘上下滑 → 音量
 *   · 右边缘上下滑 → 亮度
 *   · 双击 → 播放/暂停（不弹出控制条）
 *   · 单击 → 交给 PlayerView 弹控制条
 */
internal fun PhonePlayerActivity.setupTouchSeek(view: PlayerView) {
    val slop = ViewConfiguration.get(this).scaledTouchSlop
    val doubleTapMs = ViewConfiguration.getDoubleTapTimeout()
    val longPressMs = ViewConfiguration.getLongPressTimeout().toLong()
    val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

    // 边缘调节区：左右各占屏宽 16%，中间区域不触发音量/亮度，
    // 避免下拉系统任务栏时误触。
    val edgeZone = 0.16f

    // 手势类型：用 Int 常量而不是 enum（enum 不能定义在函数内部）
    val G_NONE = 0; val G_SEEK = 1; val G_VOLUME = 2; val G_BRIGHTNESS = 3
    var gesture = G_NONE
    var downX = 0f
    var downY = 0f
    var startPos = 0L
    var targetPos = 0L
    var startVolume = 0
    var startBrightness = 0.5f
    var lastTapMs = 0L

    view.setOnTouchListener { v, event ->
        if (screenLocked) return@setOnTouchListener true
        val p = player
        if (p == null) {
            // 解析直链的这几秒里播放器还是 null，而 PlayerView 自己的单击分支带了
            // player == null 判空，于是点屏幕完全没反应、只剩转圈。这里手动把控制条叫出来，
            // 至少让用户看到进度条和时间（此时是 00:00，按钮点下去是 no-op，不会崩）。
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                playerView?.showController()
                controllerShownWhileLoading = true
            }
            return@setOnTouchListener false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                startPos = p.currentPosition
                targetPos = startPos
                gesture = G_NONE

                // 起始音量 / 亮度快照，滑动时以它为基准增量
                startVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                startBrightness = window.attributes.screenBrightness.takeIf { it > 0f } ?: 0.5f

                // 双击暂停：两次 DOWN 间隔 < doubleTapTimeout → 切换播放
                val now = System.currentTimeMillis()
                if (now - lastTapMs < doubleTapMs) {
                    cancelLongPress()
                    if (p.isPlaying) p.pause() else p.play()
                    updatePlayPauseLabel()
                    // 消费掉这次 DOWN，并隐藏控制条，避免双击时弹出进度条/功能栏
                    playerView?.hideController()
                    lastTapMs = 0L
                    true
                } else {
                    lastTapMs = now
                    val trigger = Runnable {
                        val currentPlayer = player ?: return@Runnable
                        longPressRunnable = null
                        speedBeforeLongPress = currentPlayer.playbackParameters.speed
                        longPressActive = true
                        longPressHintVisible = true
                        currentPlayer.setPlaybackSpeed(2f)
                        speedView?.text = formatSpeed(2f)
                    }
                    longPressRunnable = trigger
                    gestureHandler.postDelayed(trigger, longPressMs)
                    false
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (longPressActive) return@setOnTouchListener true
                val dx = event.x - downX
                val dy = event.y - downY
                if (gesture == G_NONE) {
                    val adx = abs(dx)
                    val ady = abs(dy)
                    if (adx <= slop && ady <= slop) return@setOnTouchListener false
                    cancelLongPress()
                    val w = v.width.coerceAtLeast(1)
                    gesture = when {
                        adx > ady * 1.4f -> G_SEEK
                        downX < w * edgeZone -> G_VOLUME
                        downX > w * (1f - edgeZone) -> G_BRIGHTNESS
                        else -> G_NONE  // 中间区域竖向滑动不处理，避免误触
                    }
                }
                when (gesture) {
                    G_SEEK -> {
                        val duration = p.duration
                        if (duration <= 0) return@setOnTouchListener false
                        // 滑过整屏只挪 0.4 倍时长：原来 1.5 倍时随手一滑就跳过一大段
                        val span = duration * SEEK_SPAN_RATIO * (dx / v.width.coerceAtLeast(1))
                        targetPos = (startPos + span.toLong()).coerceIn(0L, duration)
                        showSeekPreview("${fmtTime(targetPos)} / ${fmtTime(duration)}")
                        true
                    }
                    G_VOLUME -> {
                        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        // 滑过整屏高度 ≈ 0.75 倍满量程：1.5 倍时随便一滑就拉满，降一档
                        val delta = (-dy / v.height.coerceAtLeast(1)) * max * 0.75f
                        val vol = (startVolume + delta).toInt().coerceIn(0, max)
                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, vol, 0)
                        showSeekPreview("音量 ${vol * 100 / max.coerceAtLeast(1)}%")
                        true
                    }
                    G_BRIGHTNESS -> {
                        // 滑过整屏高度 ≈ 0.5 倍量程：和音量一样降一档，免得轻扫就到底
                        val delta = (-dy / v.height.coerceAtLeast(1)) * 0.5f
                        val b = (startBrightness + delta).coerceIn(0.01f, 1f)
                        window.attributes = window.attributes.apply { screenBrightness = b }
                        showSeekPreview("亮度 ${(b * 100).toInt()}%")
                        true
                    }
                    G_NONE -> false
                    else -> false
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (finishLongPress()) {
                    gesture = G_NONE
                    return@setOnTouchListener true
                }
                when (gesture) {
                    G_SEEK -> {
                        p.seekTo(targetPos)
                        showSeekPreview("${fmtTime(targetPos)} / ${fmtTime(p.duration)}")
                        true
                    }
                    G_VOLUME, G_BRIGHTNESS -> true
                    // 没有识别到手势（单击）：返回 false，让 PlayerView 弹控制条
                    G_NONE -> false
                    else -> false
                }.also { gesture = G_NONE }
            }

            else -> false
        }
    }
}

internal fun PhonePlayerActivity.cancelLongPress() {
    longPressRunnable?.let(gestureHandler::removeCallbacks)
    longPressRunnable = null
}

internal fun PhonePlayerActivity.finishLongPress(): Boolean {
    cancelLongPress()
    if (!longPressActive) return false
    longPressActive = false
    longPressHintVisible = false
    val restoreSpeed = speedBeforeLongPress ?: speedState
    speedBeforeLongPress = null
    player?.setPlaybackSpeed(restoreSpeed)
    speedView?.text = formatSpeed(restoreSpeed)
    return true
}

internal fun PhonePlayerActivity.showSeekPreview(text: String) {
    seekPreview = text
    seekPreviewJob?.cancel()
    seekPreviewJob = lifecycleScope.launch {
        delay(900)
        seekPreview = null
    }
}

internal fun PhonePlayerActivity.seekBy(deltaMs: Long) {
    val p = player ?: return
    val duration = p.duration.takeIf { it > 0 } ?: return
    val target = (p.currentPosition + deltaMs).coerceIn(0L, duration)
    p.seekTo(target)
    showSeekPreview("${fmtTime(target)} / ${fmtTime(duration)}")
}

internal fun PhonePlayerActivity.displayTitle(item: MediaEntity): String =
    if (item.usesSourceEpisodeName) {
        item.title
    } else if (item.kind == MediaKind.EPISODE && item.episode > 0) {
        "%s  S%02dE%02d".format(item.title, item.season, item.episode)
    } else {
        item.title
    }

internal fun PhonePlayerActivity.updateCastButton() {
    val view = castView ?: return
    val connected = castDevice != null
    view.contentDescription = if (connected) "投屏中，点击管理" else "投屏"
    view.setColorFilter(
        if (connected) AppPalette.current.brandDark.toArgb() else android.graphics.Color.WHITE
    )
}

internal fun PhonePlayerActivity.onCastClick() {
    if (current == null) return
    if (castDevice == null && playback.resolvedUrl.isBlank()) {
        showToast("正在解析播放地址，请稍后再试", isError = true)
        return
    }
    showCastDialog = true
    startCastDiscovery()
}

internal fun PhonePlayerActivity.startCastDiscovery() {
    castScanJob?.cancel()
    castDevices = emptyList()
    castError = null
    castScanning = true
    castScanJob = lifecycleScope.launch {
        try {
            val list = DlnaClient.discover(applicationContext)
            castDevices = list
            castScanning = false
            if (list.isEmpty()) {
                castError = "未发现可投屏设备，请确认手机与电视/盒子在同一 Wi-Fi"
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            castScanning = false
            castError = "搜索失败：${t.message ?: "未知错误"}"
        }
    }
}

internal fun PhonePlayerActivity.connectCast(device: DlnaDevice) {
    val url = playback.resolvedUrl
    if (url.isBlank()) {
        showCastDialog = false
        showToast("当前没有可投屏的播放地址", isError = true)
        return
    }
    val title = current?.let { displayTitle(it) }.orEmpty()
    val startMs = player?.currentPosition ?: 0L
    castScanJob?.cancel()
    castConnectJob?.cancel()
    castConnecting = true
    castError = null
    castConnectJob = lifecycleScope.launch {
        try {
            val previous = castDevice
            if (previous != null) {
                runCatching { DlnaClient.stop(previous) }
                castDevice = null
                updateCastButton()
            }
            castProxy?.stop()
            castProxy = null
            showToast("正在连接 ${device.name}...")
            val headers = playback.resolvedHeaders
            // 统一走手机端中继：由手机带上原始请求头拉流，并跟随重定向、改写 HLS 分片地址；
            // 电视只访问手机局域网地址，拿到带正确扩展名的 HTTP 流
            val proxy = LocalCastProxy.start()?.also { castProxy = it }
            val castUrl = when {
                proxy != null -> proxy.urlFor(url, headers)
                isLoopbackCastUrl(url) || headers.isNotEmpty() ->
                    throw IllegalStateException("无法获取本机局域网地址，请确认已连接 Wi-Fi")
                else -> url
            }
            DlnaClient.play(device, castUrl, title, startMs, inferCastMime(url))
            castDevice = device
            player?.pause()
            updatePlayPauseLabel()
            showCastDialog = false
            updateCastButton()
            showToast("已投屏到 ${device.name}")
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            castProxy?.stop()
            castProxy = null
            updateCastButton()
            showToast("投屏失败：${t.message ?: "连接设备失败"}", isError = true)
        } finally {
            castConnecting = false
        }
    }
}

internal fun PhonePlayerActivity.stopCast() {
    val device = castDevice
    castConnectJob?.cancel()
    castConnecting = false
    castProxy?.stop()
    castProxy = null
    castDevice = null
    updateCastButton()
    if (device == null) return
    lifecycleScope.launch {
        runCatching { DlnaClient.stop(device) }
        showToast("已停止投屏")
    }
}

internal fun PhonePlayerActivity.onCastDialogDismiss() {
    castScanJob?.cancel()
    castScanning = false
    if (castConnecting) {
        castConnectJob?.cancel()
        castConnecting = false
        castProxy?.stop()
        castProxy = null
        updateCastButton()
    }
    showCastDialog = false
}

internal fun isLoopbackCastUrl(url: String): Boolean {
    val host = runCatching { java.net.URI(url).host }.getOrNull().orEmpty()
    return host.equals("localhost", ignoreCase = true) ||
        host == "127.0.0.1" || host == "::1" || host == "[::1]"
}


/**
 * 「片头|片尾」按钮：全局开关 + 剧集才显示；文案随配置变化。
 * 片头显示绝对跳过时点；片尾显示用户设的绝对时间点（outroPositionMs）。
 * 片头 + 片尾都配置时分上下两层各带时间（10sp 两行）。
 */
internal fun PhonePlayerActivity.updateIntroButton() {
    val cur = current
    val isSeries = cur != null && cur.kind == MediaKind.EPISODE && cur.seriesKey.isNotBlank()
    introView?.visibility =
        if (Prefs.skipIntroEnabled && isSeries) View.VISIBLE else View.GONE
    val hasIntro = introSkipMs > 0L
    val hasOutro = outroPositionMs > 0L
    introView?.text = when {
        hasIntro && hasOutro ->
            "片头 ${fmtIntroMs(introSkipMs)}\n片尾 ${fmtIntroMs(outroPositionMs)}"
        hasIntro -> "片头 ${fmtIntroMs(introSkipMs)}"
        hasOutro -> "片尾 ${fmtIntroMs(outroPositionMs)}"
        else -> "片头|片尾"
    }
    introView?.textSize = if (hasIntro && hasOutro) 10f else 13f
}

/** 「片头|片尾」点击：弹 Compose AlertDialog（与字幕弹框同样式），让用户选片头或片尾 */
internal fun PhonePlayerActivity.onSkipClick() {
    val cur = current ?: return
    if (cur.kind != MediaKind.EPISODE || cur.seriesKey.isBlank()) return
    showSkipChooser = true
}

/**
 * 设置片头：
 * · 未配置 → 把当前播放位置写为片头终点（>10 分钟拒绝）；
 * · 已配置 → 弹 Compose AlertDialog（改为当前位置 / 清除 / 取消）。
 */
internal fun PhonePlayerActivity.onIntroOption() {
    val p = player ?: return
    val cur = current ?: return
    if (cur.kind != MediaKind.EPISODE || cur.seriesKey.isBlank()) return
    val pos = p.currentPosition
    if (introSkipMs > 0L) {
        showIntroConfig = true
        return
    }
    val issue = IntroOutroPolicy.introPositionIssue(pos)
    if (issue != null) {
        showToast(IntroOutroPolicy.introPositionMessage(issue), isError = true)
        return
    }
    saveIntroSkip(cur.seriesKey, pos)
}

/**
 * 设置片尾：存当前播放位置为片尾绝对时间点。
 * · 已配置 → 弹 AlertDialog（改为当前位置 / 清除 / 取消）；
 * · 未配置 → 直接存当前位置。
 */
internal fun PhonePlayerActivity.onOutroOption() {
    val cur = current ?: return
    if (cur.kind != MediaKind.EPISODE || cur.seriesKey.isBlank()) return
    if (outroPositionMs > 0L) {
        showOutroConfig = true
        return
    }
    saveOutroPosition(cur.seriesKey, player?.currentPosition ?: 0L)
}

/** 写片尾绝对位置（0=清除），同步落盘后刷新按钮文案 */
internal fun PhonePlayerActivity.saveOutroPosition(seriesKey: String, posMs: Long) {
    playback.saveOutroPosition(seriesKey, posMs)
}

/** 写片头时长到剧集壳行（0=清除），成功后刷新按钮文案 */
internal fun PhonePlayerActivity.saveIntroSkip(seriesKey: String, ms: Long) {
    playback.saveIntroSkip(seriesKey, ms)
}

/** 片头片尾轮询由 PlaybackController 统一驱动 */
internal fun PhonePlayerActivity.startSkipTicker() {
    playback.startTicker()
}

internal fun PhonePlayerActivity.playEpisode(episode: MediaEntity) {
    if (episode.uri.isBlank()) return
    if (castDevice != null) stopCast()
    playback.switchEpisode(episode)
}

internal fun PhonePlayerActivity.playNext() {
    if (castDevice != null) stopCast()
    playback.playNext()
}

internal fun PhonePlayerActivity.playPrevious() {
    if (castDevice != null) stopCast()
    playback.playPrevious()
}

internal fun PhonePlayerActivity.cycleSpeed() {
    finishLongPress()
    val next = SPEEDS[(SPEEDS.indexOfFirst { abs(it - speedState) < 0.01f } + 1) % SPEEDS.size]
    speedState = next
    player?.setPlaybackSpeed(next)
    speedView?.text = formatSpeed(next)
}

internal fun PhonePlayerActivity.cycleAspect() {
    resizeModeState = (resizeModeState + 1) % 3
    playerView?.setResizeMode(
        when (resizeModeState) {
            1 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            2 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
    )
    aspectView?.text = aspectLabel()
}

internal fun PhonePlayerActivity.aspectLabel(): String = when (resizeModeState) {
    1 -> "铺满"
    2 -> "缩放"
    else -> "适应"
}

internal fun PhonePlayerActivity.orientationIcon(): Int =
    if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
        R.drawable.doudou_ic_fullscreen_exit
    else R.drawable.doudou_ic_fullscreen

internal fun PhonePlayerActivity.formatSpeed(speed: Float): String =
    if (speed == speed.toInt().toFloat()) "${speed.toInt()}.0x" else "${speed}x"

/** 字幕外观：背景不透明度 + 字号 */
internal fun PhonePlayerActivity.applySubtitleStyle() {
    val sv = playerView?.subtitleView ?: return
    val bg = android.graphics.Color.argb(
        (subtitleBgAlpha.coerceIn(0f, 1f) * 255f).toInt(), 0, 0, 0
    )
    sv.setStyle(
        // 形参顺序是 (前景, 字底, 窗口底, 描边类型, 描边色, 字体) —— 与 TV 端同一处笔误，一起修。
        androidx.media3.ui.CaptionStyleCompat(
            android.graphics.Color.WHITE,
            bg,
            bg,
            androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_NONE,
            android.graphics.Color.TRANSPARENT,
            null
        )
    )
    sv.setFixedTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, subtitleTextSize)
}

internal fun PhonePlayerActivity.toggleOrientation() {
    val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    requestedOrientation =
        if (isLandscape) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
}

// ---------- 轨道选择（音轨 / 字幕 独立处理，避免互相覆盖导致报错） ----------
//
// 根因：原来的实现把音轨和字幕混在同一个 loadTracks 列表里，
// selectTrack 时用 builder.setOverrideForType 同时改 audio 和 text 的参数，
// 但 TrackOption 里存的 group 是 loadTracks 当时的快照，播放器在 seek / 网络抖动后
// currentTracks.groups 会变，旧 group.mediaTrackGroup 传给 TrackSelectionOverride
// 会被 Media3 判为"不在当前轨道列表"，直接抛 PlaybackException → 视频报错停止。
//
// 修复：1. 音轨 / 字幕 分开加载、分开选择；
//      2. 每次 select 时重新从 player.currentTracks.groups 找当前最新的 group 引用。

internal fun PhonePlayerActivity.loadAudioTracks(): List<TrackOption> {
    val p = player ?: return emptyList()
    val out = mutableListOf<TrackOption>()
    for (group in p.currentTracks.groups) {
        if (group.type != C.TRACK_TYPE_AUDIO) continue
        for (i in 0 until group.length) {
            val format = group.getTrackFormat(i)
            if (format.sampleMimeType == null) continue
            val label = buildString {
                append(format.label ?: format.language ?: "音轨")
                format.channelCount.takeIf { it > 0 }?.let { append(" · ${it}声道") }
                format.bitrate.takeIf { it > 0 }?.let { append(" · ${it / 1000}kbps") }
            }
            out += TrackOption(label, C.TRACK_TYPE_AUDIO, group, i, group.isTrackSelected(i))
        }
    }
    return out
}

internal fun PhonePlayerActivity.loadSubtitleTracks(): List<TrackOption> {
    val p = player ?: return emptyList()
    val disabled = p.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
    val out = mutableListOf<TrackOption>()
    for (group in p.currentTracks.groups) {
        if (group.type != C.TRACK_TYPE_TEXT) continue
        for (i in 0 until group.length) {
            val format = group.getTrackFormat(i)
            val label = format.label ?: format.language ?: "字幕"
            out += TrackOption(label, C.TRACK_TYPE_TEXT, group, i,
                !disabled && group.isTrackSelected(i))
        }
    }
    val firstGroup = p.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_TEXT }
    out += TrackOption("关闭字幕", C.TRACK_TYPE_TEXT,
        firstGroup ?: return out, -1, disabled)
    return out
}

internal fun PhonePlayerActivity.selectAudio(option: TrackOption) {
    val p = player ?: return
    // 关键：每次从当前 currentTracks 里找最新的 group，不用 Dialog 里快照的旧 group
    val targetMediaGroup = option.group.mediaTrackGroup
    val freshGroup = p.currentTracks.groups.firstOrNull { it.mediaTrackGroup === targetMediaGroup }
        ?: return
    val builder = p.trackSelectionParameters.buildUpon()
    builder.setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
    builder.setOverrideForType(
        TrackSelectionOverride(freshGroup.mediaTrackGroup, option.trackIndex)
    )
    p.trackSelectionParameters = builder.build()
}

internal fun PhonePlayerActivity.selectSubtitle(option: TrackOption) {
    val p = player ?: return
    val builder = p.trackSelectionParameters.buildUpon()
    if (option.trackIndex < 0) {
        // Media3 单参数 API：setTrackTypeDisabled 后 Media3 自动忽略该 type 的所有 override，
        // 因此不需要额外调用 clearOverrideForType（这个方法在当前版本也不存在）
        builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
    } else {
        builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        val targetMediaGroup = option.group.mediaTrackGroup
        val freshGroup = p.currentTracks.groups.firstOrNull { it.mediaTrackGroup === targetMediaGroup }
            ?: return
        builder.setOverrideForType(
            TrackSelectionOverride(freshGroup.mediaTrackGroup, option.trackIndex)
        )
    }
    p.trackSelectionParameters = builder.build()
}

internal fun PhonePlayerActivity.subtitleStyleLabel(): String {
    val bg = (subtitleBgAlpha * 100).toInt()
    return "背景 ${bg}% · ${subtitleTextSize.toInt()}sp"
}


/**
 * 缓冲状态下开始/停止 500ms 轮询。
 * 手机端没有 TV 端那样的常驻进度 ticker（控制条自己刷），所以缓冲期间临时起一个循环，
 * 让「下载速度」是活的而不是进门时的一次性快照。
 */
internal fun PhonePlayerActivity.watchBuffering() {
    val p = player ?: return
    val buffering = p.playbackState == Player.STATE_BUFFERING && p.playWhenReady
    if (!buffering) {
        bufferJob?.cancel()
        bufferJob = null
        bufferHint = null
        return
    }
    bufferHint = buildBufferHint(p)
    if (bufferJob?.isActive == true) return
    // 新一轮缓冲重新起算网速窗口，避免把上一轮的字节算进来
    speedWindowAt = 0L
    downloadBps = -1L
    bufferJob = lifecycleScope.launch {
        while (true) {
            delay(500)
            val cur = player ?: break
            // 与 TV 端同款：每攒满 1 秒刷新一次实测下载速度
            sampleDownloadSpeed()
            val hint = buildBufferHint(cur)
            bufferHint = hint
            if (hint == null) break
        }
        bufferJob = null
    }
}

/** 只在「已按下播放但数据还没到」时给出提示文本，其余情况返回 null */
internal fun PhonePlayerActivity.buildBufferHint(p: Player): String? {
    if (p.playbackState != Player.STATE_BUFFERING) return null
    if (!p.playWhenReady) return null
    val speedText = if (downloadBps < 0L) "测速中" else fmtSpeed(downloadBps)
    val bps = videoBitrateBps(p)
    return if (bps > 0) {
        "缓冲中 · 下载 $speedText · 这条流 ${"%.1f".format(bps / 1_000_000.0)} Mbps"
    } else {
        "缓冲中 · 下载 $speedText"
    }
}

/**
 * 每攒满 1 秒刷新一次实测网速（与 TV 端同款窗口算法）。
 * 只读 [DownloadMeter] 的累计值，不干扰播放器；取不到增量时保留上一次的值，
 * 避免 500ms 轮询把数字刷成 0 造成视觉抖动。
 */
internal fun PhonePlayerActivity.sampleDownloadSpeed() {
    val now = SystemClock.elapsedRealtime()
    val bytes = DownloadMeter.totalBytes
    if (speedWindowAt == 0L) {
        speedWindowAt = now
        speedWindowBytes = bytes
        return
    }
    val elapsed = now - speedWindowAt
    if (elapsed < 1_000L) return
    val delta = bytes - speedWindowBytes
    if (delta > 0L) {
        downloadBps = delta * 1000L / elapsed
        speedWindowAt = now
        speedWindowBytes = bytes
    }
}

internal fun PhonePlayerActivity.fmtSpeed(bytesPerSec: Long): String = when {
    bytesPerSec >= 1_000_000L -> "%.1f MB/s".format(bytesPerSec / 1_000_000.0)
    else -> "%.0f KB/s".format(bytesPerSec / 1024.0)
}

/** 当前视频轨的声明码率（bit/s）；容器没写或还拿不到轨信息时返回 0 */
internal fun PhonePlayerActivity.videoBitrateBps(p: Player): Int {
    val group = p.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO } ?: return 0
    val index = (0 until group.length).firstOrNull { group.isTrackSelected(it) } ?: 0
    val bitrate = runCatching { group.getTrackFormat(index).bitrate }.getOrNull()
    return if (bitrate != null && bitrate > 0) bitrate else 0
}


