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
import com.chen.doudoutv.data.MediaRepository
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
import com.chen.doudoutv.player.cast.DlnaDevice
import com.chen.doudoutv.ui.components.usesSourceEpisodeName
import com.chen.doudoutv.ui.detail.fmtIntroMs
import com.chen.doudoutv.ui.player.IntroOutroPolicy
import com.chen.doudoutv.ui.player.PlayerPillBackground
import com.chen.doudoutv.ui.theme.AppColors
import com.chen.doudoutv.ui.theme.DouDouTvTheme
import com.chen.doudoutv.ui.theme.Radius
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs


@Composable
internal fun PhonePlayerActivity.PhonePlayerContent() {
        DouDouTvTheme {
            // toast 队列驱动：当前条目显示完自动轮显队列下一条；
            // 错误类停留更久（3.5s），保证「错误显示完才轮到下一条」，不被后续成功消息冲掉
            LaunchedEffect(toastState) {
                val cur = toastState ?: return@LaunchedEffect
                delay(if (cur.isError) 3_500L else 2_500L)
                while (true) {
                    val next = toastQueue.removeFirstOrNull()
                    if (next == null) break
                    if (next != cur) {
                        toastState = next
                        return@LaunchedEffect
                    }
                    // 与刚显示完的同文本条目直接丢弃，避免同内容卡在同一帧没有计时器
                }
                toastState = null
            }
            PlayerScreen(
                toast = toastState,
                seekPreview = seekPreview,
                buffering = bufferHint,
                longPressSpeed = longPressHintVisible,
                onViewCreated = { view, _ ->
                    playerView = view
                    player?.let { view.player = it }
                    bindController(view)
                    setupTouchSeek(view)
                    applySubtitleStyle()
                },
                updateResizeMode = { view ->
                    view.setResizeMode(
                        when (resizeModeState) {
                            1 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                            2 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                        }
                    )
                }
            )

            if (showAudioDialog) {
                AudioDialog(
                    tracks = loadAudioTracks(),
                    onDismiss = { showAudioDialog = false },
                    onSelect = { selectAudio(it); showAudioDialog = false }
                )
            }

            if (showSubtitleDialog) {
                SubtitleDialog(
                    tracks = loadSubtitleTracks(),
                    styleLabel = subtitleStyleLabel(),
                    onDismiss = { showSubtitleDialog = false },
                    onSelect = { selectSubtitle(it); showSubtitleDialog = false },
                    onStyle = {
                        showSubtitleDialog = false
                        showSubtitleStyleDialog = true
                    }
                )
            }

            if (showSubtitleStyleDialog) {
                SubtitleStyleDialog(
                    bgAlpha = subtitleBgAlpha,
                    textSize = subtitleTextSize,
                    onChange = { bg, size ->
                        subtitleBgAlpha = bg
                        subtitleTextSize = size
                        applySubtitleStyle()
                        prefs.edit()
                            .putFloat(KEY_SUBTITLE_BG_ALPHA, bg)
                            .putFloat(KEY_SUBTITLE_TEXT_SIZE, size)
                            .apply()
                    },
                    onDismiss = { showSubtitleStyleDialog = false }
                )
            }

            if (showEpisodeDialog) {
                EpisodeDialog(
                    episodes = episodeList,
                    current = current,
                    onDismiss = { showEpisodeDialog = false },
                    onSelect = {
                        showEpisodeDialog = false
                        playEpisode(it)
                    }
                )
            }

            if (showSkipChooser) {
                SkipChooserDialog(
                    onDismiss = { showSkipChooser = false },
                    onPickIntro = { showSkipChooser = false; onIntroOption() },
                    onPickOutro = { showSkipChooser = false; onOutroOption() }
                )
            }

            if (showIntroConfig) {
                val pos = player?.currentPosition ?: 0L
                val seriesKey = current?.seriesKey ?: ""
                IntroConfigDialog(
                    currentMs = introSkipMs,
                    curPosMs = pos,
                    onDismiss = { showIntroConfig = false },
                    onSetCur = { showIntroConfig = false; if (pos > 0L) saveIntroSkip(seriesKey, pos) },
                    onClear = { showIntroConfig = false; saveIntroSkip(seriesKey, 0L) }
                )
            }

            if (showOutroConfig) {
                val seriesKey = current?.seriesKey ?: ""
                OutroConfigDialog(
                    currentMs = outroPositionMs,
                    onDismiss = { showOutroConfig = false },
                    onSetCur = { showOutroConfig = false; saveOutroPosition(seriesKey, player?.currentPosition ?: 0L) },
                    onClear = { showOutroConfig = false; saveOutroPosition(seriesKey, 0L) }
                )
            }

            if (showCastDialog) {
                CastDialog(
                    devices = castDevices,
                    current = castDevice,
                    scanning = castScanning,
                    connecting = castConnecting,
                    error = castError,
                    onDismiss = { onCastDialogDismiss() },
                    onSelect = { connectCast(it) },
                    onStop = { stopCast(); showCastDialog = false },
                    onRetry = { startCastDiscovery() }
                )
            }
        }
}

/** 单条 toast 消息：isError 区分错误类（分优先级轮显、显示时长分档）；data 级 equals 让同文本消息不重置在屏计时 */
internal data class ToastMsg(val text: String, val isError: Boolean)

internal fun fmtTime(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

internal data class TrackOption(
    val label: String,
    val type: Int,
    /** 当前快照 group（select 时只用来取出 mediaTrackGroup 做引用比对） */
    val group: Tracks.Group,
    val trackIndex: Int,
    val selected: Boolean
)

@UnstableApi
@Composable
private fun PlayerScreen(
    toast: ToastMsg?,
    seekPreview: String?,
    buffering: String?,
    longPressSpeed: Boolean,
    onViewCreated: (PlayerView, Context) -> Unit,
    updateResizeMode: (PlayerView) -> Unit
) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val view = LayoutInflater.from(ctx)
                    .inflate(R.layout.view_doudou_player, null) as PlayerView
                onViewCreated(view, ctx)
                view
            },
            update = { view ->
                updateResizeMode(view)
            }
        )

        // ---------- 装载中的黑幕与转圈 ----------
        // 不是 Compose 浮层，而是挂在 PlayerView 里的原生 View（见 buildLoadingViews）：
        // 黑幕只盖画面，控制条照常能弹出来，转圈和播放器缓冲时那个是同款控件。

        // 长按倍速只显示轻量文字，不加底板，避免挡住画面或接住触摸。
        if (longPressSpeed) {
            Text(
                "2.0×  倍速中",
                color = Color.White.copy(alpha = 0.94f),
                style = MaterialTheme.typography.titleMedium.copy(
                    shadow = Shadow(Color.Black.copy(alpha = 0.78f), Offset(0f, 2f), 6f)
                ),
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 72.dp)
            )
        }

        // 顶部标题仅在控制条里展示；这里只保留拖动进度预览与错误提示
        if (!seekPreview.isNullOrBlank()) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 72.dp)
                    .background(Color.Black.copy(alpha = 0.72f), Radius.Md)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    seekPreview,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        if (toast != null) {
            // toast 显示在视频上部，外层显示完自动轮显队列下一条；错误类用警告橙区分通道
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 72.dp)
                    .background(Color.Black.copy(alpha = 0.72f), Radius.Md)
                    .padding(horizontal = 18.dp, vertical = 12.dp)
            ) {
                Text(
                    toast.text,
                    color = if (toast.isError) AppColors.Warn else Color.White,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        // 缓冲提示：控制条上那个转圈只说「还在等」，这里补上等了多久、这条流要多大带宽
        if (!buffering.isNullOrBlank()) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 120.dp)
                    .background(Color.Black.copy(alpha = 0.72f), Radius.Md)
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(
                    buffering,
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun AudioDialog(
    tracks: List<TrackOption>,
    onDismiss: () -> Unit,
    onSelect: (TrackOption) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
        containerColor = AppColors.Surface,
        title = { Text("音轨", color = AppColors.TextPrimary) },
        text = {
            if (tracks.isEmpty()) {
                Text("未检测到多音轨", color = AppColors.TextSecondary)
            } else {
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(tracks) { TrackRow(it) { onSelect(it) } }
                }
            }
        }
    )
}

@Composable
private fun SubtitleDialog(
    tracks: List<TrackOption>,
    styleLabel: String,
    onDismiss: () -> Unit,
    onSelect: (TrackOption) -> Unit,
    onStyle: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
        dismissButton = { TextButton(onClick = onStyle) { Text("外观 · $styleLabel") } },
        containerColor = AppColors.Surface,
        title = { Text("字幕", color = AppColors.TextPrimary) },
        text = {
            if (tracks.isEmpty()) {
                Text("未检测到可选字幕", color = AppColors.TextSecondary)
            } else {
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(tracks) { TrackRow(it) { onSelect(it) } }
                }
            }
        }
    )
}

@Composable
private fun TrackRow(option: TrackOption, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(Radius.Md)
            .background(if (option.selected) AppColors.SurfaceHi else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            option.label,
            color = if (option.selected) AppColors.Brand else AppColors.TextPrimary,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        if (option.selected) Text("✓", color = AppColors.Brand,
            style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun EpisodeDialog(
    episodes: List<MediaEntity>,
    current: MediaEntity?,
    onDismiss: () -> Unit,
    onSelect: (MediaEntity) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
        containerColor = AppColors.Surface,
        title = { Text("选集（共 ${episodes.size} 集）", color = AppColors.TextPrimary) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(episodes, key = { it.id }) { ep ->
                    val selected = current?.id == ep.id
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                            .clip(Radius.Md)
                            .background(if (selected) AppColors.SurfaceHi else Color.Transparent)
                            .clickable { onSelect(ep) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            if (ep.episode > 0) "E%02d".format(ep.episode) else "•",
                            color = if (selected) AppColors.Brand else AppColors.TextTertiary,
                            style = MaterialTheme.typography.labelMedium
                        )
                        Text(
                            ep.title,
                            color = if (selected) AppColors.Brand else AppColors.TextPrimary,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        if (selected) {
                            Text("播放中", color = AppColors.Brand,
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    )
}

/** 第一级选择框：设置片头 / 设置片尾（样式同字幕弹框） */
@Composable
private fun SkipChooserDialog(
    onDismiss: () -> Unit,
    onPickIntro: () -> Unit,
    onPickOutro: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        containerColor = AppColors.Surface,
        title = { Text("片头 / 片尾", color = AppColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(Radius.Md)
                        .background(AppColors.SurfaceHi)
                        .clickable(onClick = onPickIntro)
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "设置片头",
                        color = AppColors.TextPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Text("›", color = AppColors.TextTertiary,
                        style = MaterialTheme.typography.titleMedium)
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(Radius.Md)
                        .background(AppColors.SurfaceHi)
                        .clickable(onClick = onPickOutro)
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "设置片尾",
                        color = AppColors.TextPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Text("›", color = AppColors.TextTertiary,
                        style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    )
}

/** 片头已配置时的二次确认弹框 */
@Composable
private fun IntroConfigDialog(
    currentMs: Long,
    curPosMs: Long,
    onDismiss: () -> Unit,
    onSetCur: () -> Unit,
    onClear: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        dismissButton = { TextButton(onClick = onClear) { Text("清除") } },
        containerColor = AppColors.Surface,
        title = { Text("跳过片头", color = AppColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "当前已设置 ${fmtIntroMs(currentMs)}（全剧生效）",
                    color = AppColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(Radius.Md)
                        .background(AppColors.SurfaceHi)
                        .clickable(onClick = onSetCur)
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (curPosMs > 0L) "改为当前位置 ${fmtIntroMs(curPosMs)}" else "改为当前位置",
                        color = AppColors.Brand,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    )
}

/** 片尾已配置时的二次确认弹框 */
@Composable
private fun OutroConfigDialog(
    currentMs: Long,
    onDismiss: () -> Unit,
    onSetCur: () -> Unit,
    onClear: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        dismissButton = { TextButton(onClick = onClear) { Text("清除") } },
        containerColor = AppColors.Surface,
        title = { Text("跳过片尾", color = AppColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "当前已设置 ${fmtIntroMs(currentMs)} 处切下一集（全剧生效）",
                    color = AppColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(Radius.Md)
                        .background(AppColors.SurfaceHi)
                        .clickable(onClick = onSetCur)
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "改为当前位置",
                        color = AppColors.Brand,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    )
}

@Composable
private fun CastDialog(
    devices: List<DlnaDevice>,
    current: DlnaDevice?,
    scanning: Boolean,
    connecting: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSelect: (DlnaDevice) -> Unit,
    onStop: () -> Unit,
    onRetry: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
        dismissButton = if (current != null) {
            { TextButton(onClick = onStop) { Text("停止投屏") } }
        } else {
            null
        },
        containerColor = AppColors.Surface,
        title = { Text("投屏", color = AppColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when {
                        connecting -> "正在连接设备..."
                        scanning -> "正在搜索局域网内的可投屏设备..."
                        else -> "请选择要投屏到的设备"
                    },
                    color = AppColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall
                )
                if (current != null) {
                    Text(
                        "正在投屏到 ${current.name}",
                        color = AppColors.Brand,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (!error.isNullOrBlank() && devices.isEmpty() && !scanning) {
                    Text(error, color = AppColors.Warn, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onRetry) { Text("重新搜索") }
                }
                if (devices.isNotEmpty()) {
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(devices) { device ->
                            val active = current?.udn == device.udn && current.location == device.location
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(Radius.Md)
                                    .background(if (active) AppColors.SurfaceHi else Color.Transparent)
                                    .clickable(enabled = !connecting) { onSelect(device) }
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    device.name,
                                    color = if (active) AppColors.Brand else AppColors.TextPrimary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }
            }
        }
    )
}

@Composable
private fun SubtitleStyleDialog(
    bgAlpha: Float,
    textSize: Float,
    onChange: (Float, Float) -> Unit,
    onDismiss: () -> Unit
) {
    val bgValues = listOf(0f, 0.15f, 0.35f, 0.55f, 0.8f, 1f)
    val sizeValues = listOf(12f, 14f, 16f, 18f, 20f, 22f, 26f, 32f)

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
        containerColor = AppColors.Surface,
        title = { Text("字幕样式", color = AppColors.TextPrimary) },
        text = {
            Column {
                Text(
                    "背景不透明度  ${(bgAlpha * 100).toInt()}%",
                    color = AppColors.TextSecondary,
                    style = MaterialTheme.typography.labelMedium
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(vertical = 4.dp)
                ) {
                    bgValues.forEach { v ->
                        val selected = kotlin.math.abs(v - bgAlpha) < 0.05f
                        AppButton(
                            text = "${(v * 100).toInt()}%",
                            onClick = { onChange(v, textSize) },
                            variant = if (selected) AppButtonVariant.Primary else AppButtonVariant.Neutral,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            textStyle = MaterialTheme.typography.labelMedium,
                            minHeight = 0.dp,
                            modifier = Modifier.height(32.dp)
                        )
                    }
                }
                Text(
                    "字号  ${textSize.toInt()} sp",
                    color = AppColors.TextSecondary,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 10.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    sizeValues.forEach { v ->
                        val selected = kotlin.math.abs(v - textSize) < 1f
                        AppButton(
                            text = "${v.toInt()}sp",
                            onClick = { onChange(bgAlpha, v) },
                            variant = if (selected) AppButtonVariant.Primary else AppButtonVariant.Neutral,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            textStyle = MaterialTheme.typography.labelMedium,
                            minHeight = 0.dp,
                            modifier = Modifier.height(32.dp)
                        )
                    }
                }
            }
        }
    )
}


