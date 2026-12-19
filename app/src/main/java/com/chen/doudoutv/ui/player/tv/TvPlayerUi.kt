package com.chen.doudoutv.ui.player.tv

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.chen.doudoutv.core.Prefs
import com.chen.doudoutv.ui.theme.Radius
import kotlinx.coroutines.delay

internal const val KEY_SUBTITLE_BG_ALPHA = "subtitle_bg_alpha"
internal const val KEY_SUBTITLE_TEXT_SIZE = "subtitle_text_size"
internal const val TOOLBAR_AUTO_HIDE_MS = 10_000L

// ---------- Compose 界面 ----------

@OptIn(UnstableApi::class)
@Composable
internal fun TvPlayerActivity.TvPlayerScreen() {
    val playerActivity = this
    val ctx = LocalContext.current
    val rootFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        rootFocus.requestFocus()
        handler.post(progressTicker)
    }

    // 进度层 3 秒自动隐藏（工具栏另有一条 10 秒计时，见下）。
    // 步进预览中不隐藏：预览到一半进度层消失，「确认落点」就没了着落。
    LaunchedEffect(tick, toolbarOpen, panelTab, isPlaying) {
        if (!toolbarOpen && overlayVisible && isPlaying && !progressSeekMode) {
            delay(3_000L)
            overlayVisible = false
        }
    }

    // 工具栏 10 秒无操作自动收起（含二级菜单一起收）。
    // 比进度条长：这里要横向逛一圈按钮、再按确定进二级、再选一项。
    LaunchedEffect(tick, toolbarOpen) {
        if (toolbarOpen) {
            delay(TOOLBAR_AUTO_HIDE_MS)
            toolbarOpen = false
            panelTab = null
        }
    }

    // 提示自动消失：错误类文案长、还要用户按它决定下一步，4 秒；成功/回执 1.6 秒
    LaunchedEffect(toast) {
        if (toast != null) {
            delay(if (toastLong) 4_000L else 1_600L)
            toast = null
            toastLong = false
        }
    }
    LaunchedEffect(seekHint) {
        if (seekHint != null) {
            delay(1_200L)
            seekHint = null
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            .focusable()
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                PlayerView(c).apply {
                    useController = false
                    // 不让 PlayerView 抢占焦点，避免首次下键被原生 View 吃掉
                    isFocusable = false
                    isFocusableInTouchMode = false
                    // 电视端固定 16:9 适应，不提供比例切换
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    player = playerActivity.player
                    playerActivity.playerView = this
                    playerActivity.applySubtitleStyle()

                    // 黑幕先加、转圈后加：FrameLayout 按加入顺序叠放，转圈才在黑幕之上。
                    // 转圈用平台 ProgressBar 且不加任何自定义样式，和 PlayerView 自带那个同款；
                    // 解析期和缓冲期都由它负责（自带那个被黑幕盖住，不会两个圈重影）。
                    val shutter = View(c).apply {
                        setBackgroundColor(android.graphics.Color.BLACK)
                        layoutParams = FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT
                        )
                    }
                    addView(shutter)
                    playerActivity.shutterView = shutter

                    val bar = ProgressBar(c).apply {
                        isIndeterminate = true
                        layoutParams = FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.WRAP_CONTENT,
                            FrameLayout.LayoutParams.WRAP_CONTENT,
                            Gravity.CENTER
                        )
                    }
                    addView(bar)
                    playerActivity.loadingView = bar
                }
            },
            update = { view ->
                if (view.player !== playerActivity.player) {
                    view.player = playerActivity.player
                }
                // 从按下到新一集首帧上屏，全程黑幕 + 转圈：解析期播放器是 IDLE、
                // 缓冲期是 BUFFERING，两段连起来才不露出上一集的画面。
                val show = if (loading) View.VISIBLE else View.GONE
                loadingView?.visibility = show
                shutterView?.visibility = show
            }
        )

        // ---------- 装载中（点击播放 → 首帧出画） ----------
        // 转圈控件挂在 PlayerView 里（与它自带的缓冲转圈是同一个 ProgressBar），
        // 这里只负责按 loading 状态切换可见性，见 AndroidView 的 update。

        // ---------- 进度层 ----------
        AnimatedVisibility(
            visible = overlayVisible && !toolbarOpen,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            TvProgressBar(
                title = titleText,
                // 步进预览中位置文本与轨道实时反映预览落点（不真正 seek）
                position = if (progressSeekMode) previewPositionMs else positionMs,
                duration = durationMs,
                playing = isPlaying,
                buffering = bufferHint,
                seekMode = progressSeekMode
            )
        }

        // ---------- 功能工具栏（下键唤出） ----------
        AnimatedVisibility(
            visible = toolbarOpen,
            enter = slideInVertically { it / 3 } + fadeIn(),
            exit = slideOutVertically { it / 3 } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            TvFunctionPanel(
                tab = panelTab,
                speed = speed,
                tracks = trackOptions,
                episodes = episodes,
                currentId = current?.id ?: 0L,
                epWindowStart = epWindowStart,
                subtitleBgAlpha = subtitleBgAlpha,
                subtitleTextSize = subtitleTextSize,
                hasEpisodes = episodes.isNotEmpty(),
                // 「跳过片头|片尾」按钮：剧集 + 全局开关开启才显示
                skipVisible = Prefs.skipIntroEnabled &&
                    (current?.let {
                        it.kind == com.chen.doudoutv.data.model.MediaKind.EPISODE &&
                            it.seriesKey.isNotBlank()
                    } == true),
                introMs = introSkipMs,
                outroMs = outroPositionMs,
                decodeLabel = decodeLabel(),
                onSkipClick = { onSkipClick() },
                // 一级按钮：按确定展开/收起它的二级选项（同一个按钮再按一次收起）
                onTabChange = {
                    // 展开选集时先把窗口对到当前集，否则看到的还是上一次那一段
                    if (it == TvPanelTab.EPISODE) centerEpisodeWindow()
                    panelTab = if (panelTab == it) null else it
                    tick++
                },
                onSpeed = { cycleSpeed(it); panelTab = null },
                onTrack = { selectTrack(it); panelTab = null },
                onEpisode = { switchEpisode(it) },
                onPrevEpisode = { prevEpisode() },
                onNextEpisode = { nextEpisode() },
                onEpisodeWindow = { stepEpisodeWindow(it) },
                onSubtitleStyle = { bg, size ->
                    subtitleBgAlpha = bg
                    subtitleTextSize = size
                    applySubtitleStyle()
                    prefs?.edit()
                        ?.putFloat(KEY_SUBTITLE_BG_ALPHA, bg)
                        ?.putFloat(KEY_SUBTITLE_TEXT_SIZE, size)
                        ?.apply()
                    tick++
                }
            )
        }

        // 快进/快退时间提示
        seekHint?.let {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 46.dp)
                    .background(Color.Black.copy(alpha = 0.74f), Radius.Md)
                    .padding(horizontal = 20.dp, vertical = 10.dp)
            ) {
                Text(it, color = Color.White, style = MaterialTheme.typography.titleMedium)
            }
        }

        toast?.let {
            Box(
                Modifier
                    // 与手机端同口径：提示浮在画面上部，不挡正中画面
                    .align(Alignment.TopCenter)
                    .padding(top = 72.dp)
                    .background(Color.Black.copy(alpha = 0.74f), Radius.Md)
                    .padding(horizontal = 22.dp, vertical = 12.dp)
            ) {
                Text(it, color = Color.White, style = MaterialTheme.typography.titleMedium)
            }
        }

        // 「跳过片头|片尾」设置选择框：两行按钮，上面设置片头、下面设置片尾
        if (showSkipChooser) {
            TvSkipSettingDialog(
                onIntro = {
                    showSkipChooser = false
                    onIntroClick()
                },
                onOutro = {
                    showSkipChooser = false
                    onOutroOption()
                },
                onDismiss = { showSkipChooser = false }
            )
        }

        // 「设片头」已配置时的确认小面板：改为当前位置 / 清除 / 取消
        if (showIntroConfirm) {
            TvIntroConfirmDialog(
                introMs = introSkipMs,
                posMs = positionMs,
                onDismiss = { showIntroConfirm = false },
                onUseCurrent = {
                    showIntroConfirm = false
                    saveIntroSkip(current?.seriesKey ?: "", positionMs)
                    tick++
                },
                onClear = {
                    showIntroConfirm = false
                    saveIntroSkip(current?.seriesKey ?: "", 0L)
                    tick++
                }
            )
        }

        // 「设片尾」已配置时的确认小面板：改为当前位置 / 清除 / 取消
        if (showOutroConfirm) {
            TvOutroConfirmDialog(
                outroMs = outroPositionMs,
                onDismiss = { showOutroConfirm = false },
                onSetCurrent = {
                    showOutroConfirm = false
                    saveOutroPosition(current?.seriesKey ?: "", positionMs)
                    tick++
                },
                onClear = {
                    showOutroConfirm = false
                    saveOutroPosition(current?.seriesKey ?: "", 0L)
                    tick++
                }
            )
        }
    }
}
