package com.chen.doudoutv.player

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.danmaku.DanmakuConfig
import com.chen.doudoutv.data.live.LiveRepository
import com.chen.doudoutv.ui.theme.AppColors
import com.chen.doudoutv.ui.theme.Radius
import com.chen.doudoutv.ui.theme.TvText
import com.fongmi.android.tv.api.LiveApi
import com.fongmi.android.tv.bean.Channel
import com.fongmi.android.tv.bean.Live
import com.fongmi.android.tv.Constant
import com.fongmi.android.tv.player.PlayerManager
import com.fongmi.android.tv.player.media.PlaySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@UnstableApi
class LivePlayerActivity : ComponentActivity() {

    private var manager: PlayerManager? = null
    private var exoPlayer: ExoPlayer? = null
    private var live: Live = Live().apply { name = "Custom" }
    private var currentGroupIndex: Int = 0
    private var currentChannelIndex: Int = 0
    private var sourceUrl: String = ""
    private var sourceName: String = ""

    // ---------- 三层状态（对齐 TvPlayerActivity） ----------
    /** 进度层：底部直播进度条 + 标题 */
    private var overlayVisible by mutableStateOf(true)
    /** 功能面板：按 MENU / ↓ 唤出的一级按钮行 */
    private var toolbarOpen by mutableStateOf(false)
    /** 节目单抽屉 */
    private var drawerOpen by mutableStateOf(false)
    /** 计时 tick：每次交互都 +1，驱动 overlay 自动隐藏 */
    private var hideTick by mutableStateOf(0)
    /** 已直播秒数 */
    private var elapsedSec by mutableStateOf(0)
    /** 缓冲提示文本（有值时优先显示，否则显示「直播中」状态） */
    private var bufferingHint by mutableStateOf<String?>(null)

    private val handler = Handler(Looper.getMainLooper())

    companion object {
        const val EXTRA_GROUP = "live.group"
        const val EXTRA_CHANNEL = "live.channel"
        const val EXTRA_SOURCE_URL = "live.source_url"
        const val EXTRA_SOURCE_NAME = "live.source_name"
        fun intent(context: Context, group: String, channel: String, sourceUrl: String, sourceName: String = "") =
            Intent(context, LivePlayerActivity::class.java).apply {
                putExtra(EXTRA_GROUP, group); putExtra(EXTRA_CHANNEL, channel)
                putExtra(EXTRA_SOURCE_URL, sourceUrl); putExtra(EXTRA_SOURCE_NAME, sourceName)
            }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sourceUrl = intent.getStringExtra(EXTRA_SOURCE_URL) ?: ""
        sourceName = intent.getStringExtra(EXTRA_SOURCE_NAME) ?: ""

        val m = PlayerManager(object : PlayerManager.Callback {
            override fun onPrepare() {}
            override fun onTracksChanged() {}
            override fun onDecodeChanged() {}
            override fun onMediaOptionsChanged() {}
            override fun onError(msg: String) { android.util.Log.e("DodoLiveTV", "onError: $msg") }
            override fun onPlayerRebuild(newPlayer: Player) {}
            override fun onDanmakuSourceChanged(uri: android.net.Uri?) {}
            override fun onDanmakuConfigChanged(config: DanmakuConfig?) {}
            override fun onDanmakuEnabledChanged(enabled: Boolean) {}
            override fun onDanmakuSent(text: String?) {}
        })
        manager = m
        val p = m.player as ExoPlayer
        exoPlayer = p
        p.playWhenReady = true

        // 已直播秒数计时
        lifecycleScope.launch {
            while (true) { delay(1000); if (p.isPlaying) elapsedSec++ }
        }

        // overlay 自动隐藏（10 秒无交互）
        lifecycleScope.launch {
            var lastTick = hideTick
            while (true) {
                delay(10_000)
                if (hideTick == lastTick && !toolbarOpen && !drawerOpen && overlayVisible) {
                    overlayVisible = false
                }
                lastTick = hideTick
            }
        }

        // 缓冲提示监听
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                bufferingHint = if (playbackState == Player.STATE_BUFFERING) "缓冲中…" else null
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) bufferingHint = null
            }
        })

        setContent {
            LivePlayerRoot(
                exoPlayer = p,
                overlayVisible = overlayVisible,
                toolbarOpen = toolbarOpen,
                drawerOpen = drawerOpen,
                sourceName = sourceName,
                live = live,
                currentGroupIndex = currentGroupIndex,
                currentChannelIndex = currentChannelIndex,
                elapsedSec = elapsedSec,
                bufferingHint = bufferingHint,
                onClose = { finish() },
                onTogglePlay = { if (p.isPlaying) p.pause() else p.play(); hideTick++ },
                onPrev = { prevChannel() },
                onNext = { nextChannel() },
                onOpenDrawer = { drawerOpen = true; toolbarOpen = false; overlayVisible = false },
                onCloseDrawer = { drawerOpen = false; hideTick++ },
                onSwitchChannel = { g, c -> currentGroupIndex = g; currentChannelIndex = c; playCurrentChannel(); hideTick++ }
            )
        }

        lifecycleScope.launch {
            val parsed = runCatching { LiveRepository.parse(sourceUrl) }.getOrNull()
            if (parsed != null) {
                live = parsed
                val groups = live.groups.filter { it.channel.isNotEmpty() }
                currentGroupIndex = groups.indexOfFirst { it.name == intent.getStringExtra(EXTRA_GROUP) }.coerceAtLeast(0)
                currentChannelIndex = groups.getOrNull(currentGroupIndex)?.channel
                    ?.indexOfFirst { it.name == intent.getStringExtra(EXTRA_CHANNEL) }?.coerceAtLeast(0) ?: 0
            }
            playCurrentChannel()
        }
    }

    // ---------- 按键分层（对齐 TvPlayerActivity dispatchKeyEvent） ----------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)

        // 节目单抽屉开着：Back 先关抽屉，其他交给抽屉内部焦点
        if (drawerOpen) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                drawerOpen = false; hideTick++; return true
            }
            return super.dispatchKeyEvent(event)
        }

        // 工具栏开着：Back 关 toolbar，MENU 关 toolbar；方向键交给 Compose 焦点 + tick
        if (toolbarOpen) {
            val closed = when (event.keyCode) {
                KeyEvent.KEYCODE_BACK -> { toolbarOpen = false; hideTick++; true }
                KeyEvent.KEYCODE_MENU -> { toolbarOpen = false; hideTick++; true }
                else -> false
            }
            if (closed) return true
            hideTick++
            return super.dispatchKeyEvent(event)
        }

        // 工具栏关着：MENU / ↓ 唤 toolbar；方向键唤 overlay；Back 先关 overlay 再退出
        return when (event.keyCode) {
            KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                toolbarOpen = true; overlayVisible = false; hideTick++; true
            }
            KeyEvent.KEYCODE_BACK -> {
                if (overlayVisible) {
                    overlayVisible = false; hideTick++; true
                } else {
                    super.dispatchKeyEvent(event)
                }
            }
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                overlayVisible = true; hideTick++; true
            }
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER -> {
                if (exoPlayer?.isPlaying == true) exoPlayer?.pause() else exoPlayer?.play()
                hideTick++; true
            }
            else -> super.dispatchKeyEvent(event)
        }
    }

    // ---------- 频道切换 ----------

    private fun currentChannel(): Channel? {
        val groups = live.groups.filter { it.channel.isNotEmpty() }
        return groups.getOrNull(currentGroupIndex)?.channel?.getOrNull(currentChannelIndex)
    }

    private fun prevChannel() {
        val groups = live.groups.filter { it.channel.isNotEmpty() }
        if (groups.isEmpty()) return
        currentChannelIndex = (currentChannelIndex - 1 + groups[currentGroupIndex].channel.size) % groups[currentGroupIndex].channel.size
        playCurrentChannel()
    }
    private fun nextChannel() {
        val groups = live.groups.filter { it.channel.isNotEmpty() }
        if (groups.isEmpty()) return
        currentChannelIndex = (currentChannelIndex + 1) % groups[currentGroupIndex].channel.size
        playCurrentChannel()
    }

    private fun playCurrentChannel() {
        lifecycleScope.launch {
            val ch = currentChannel() ?: return@launch
            elapsedSec = 0
            val (url, headers) = try {
                withContext(Dispatchers.IO) {
                    val result = LiveApi.getUrl(ch)
                    val real = result.realUrl?.takeIf { it.isNotBlank() } ?: ch.current ?: ""
                    android.util.Log.i("DodoLiveTV", "realUrl=[$real] headers=${result.header}")
                    real to result.header
                }
            } catch (e: Exception) {
                android.util.Log.e("DodoLiveTV", "getUrl failed", e)
                ch.current to emptyMap()
            }
            val spec = PlaySpec.from("tv-live/${ch.name}", url, headers, MediaMetadata.Builder().setTitle(ch.name).build()).checkUa()
            android.util.Log.i("DodoLiveTV", "play url=[$url]")
            manager?.start(spec, Constant.TIMEOUT_PLAY, 0L)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        manager?.release(); manager = null
    }
}

// ============================================================================
// Compose UI
// ============================================================================

@UnstableApi
@Composable
private fun LivePlayerRoot(
    exoPlayer: ExoPlayer,
    overlayVisible: Boolean,
    toolbarOpen: Boolean,
    drawerOpen: Boolean,
    sourceName: String,
    live: Live,
    currentGroupIndex: Int,
    currentChannelIndex: Int,
    elapsedSec: Int,
    bufferingHint: String?,
    onClose: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onOpenDrawer: () -> Unit,
    onCloseDrawer: () -> Unit,
    onSwitchChannel: (Int, Int) -> Unit
) {
    val groups = live.groups.filter { it.channel.isNotEmpty() }
    val currentCh = groups.getOrNull(currentGroupIndex)?.channel?.getOrNull(currentChannelIndex)
    val elapsedText = "%02d:%02d:%02d".format(elapsedSec / 3600, (elapsedSec / 60) % 60, elapsedSec % 60)

    Box(Modifier.fillMaxSize()) {
        // 底层：PlayerView
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx -> PlayerView(ctx).apply {
                player = exoPlayer
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                useController = false
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            }}
        )

        // ---------- 进度层：TvProgressBar 风格 ----------
        AnimatedVisibility(
            visible = overlayVisible && !toolbarOpen && !drawerOpen,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            LiveProgressBar(
                title = currentCh?.name ?: "加载中...",
                sourceName = sourceName,
                elapsed = elapsedText,
                playing = exoPlayer.isPlaying,
                buffering = bufferingHint
            )
        }

        // ---------- 功能面板层：TvFunctionPanel 风格 ----------
        AnimatedVisibility(
            visible = toolbarOpen && !drawerOpen,
            enter = slideInVertically { it / 3 } + fadeIn(),
            exit = slideOutVertically { it / 3 } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            LiveFunctionPanel(
                channelName = currentCh?.name ?: "",
                playing = exoPlayer.isPlaying,
                onPrev = onPrev,
                onTogglePlay = onTogglePlay,
                onNext = onNext,
                onOpenDrawer = onOpenDrawer,
                onClose = onClose
            )
        }

        // ---------- 节目单抽屉 ----------
        AnimatedVisibility(
            visible = drawerOpen,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxSize(0.42f).fillMaxHeight()
        ) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.88f)).padding(20.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("节目单", color = TvText.Title, fontSize = 20.sp, fontWeight = FontWeight(700))
                    Row {
                        groups.forEachIndexed { idx, g ->
                            val selected = idx == currentGroupIndex
                            Box(Modifier.clip(RoundedCornerShape(8.dp))
                                .background(if (selected) AppColors.Brand.copy(alpha = 0.3f) else Color.Transparent)
                                .border(1.dp, if (selected) AppColors.Brand else AppColors.Hairline, RoundedCornerShape(8.dp))
                                .clickable { onSwitchChannel(idx, 0) }
                                .padding(horizontal = 12.dp, vertical = 6.dp)) {
                                Text(g.name, color = if (selected) AppColors.OnBrand else TvText.Section, fontSize = 13.sp)
                            }
                            Spacer(Modifier.width(6.dp))
                        }
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(groups.getOrNull(currentGroupIndex)?.channel.orEmpty()) { ch ->
                            val idx = groups[currentGroupIndex].channel.indexOf(ch)
                            val selected = idx == currentChannelIndex
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                                .background(if (selected) AppColors.Brand.copy(alpha = 0.2f) else Color.Transparent)
                                .clickable { onSwitchChannel(currentGroupIndex, idx) }
                                .padding(horizontal = 10.dp, vertical = 8.dp)) {
                                Text(ch.name, color = if (selected) AppColors.OnBrand else TvText.Title, fontSize = 14.sp, modifier = Modifier.weight(1f))
                                Text(ch.number, color = TvText.Meta, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        // 全黑空态时：点击屏幕重新唤出 overlay
        if (!overlayVisible && !toolbarOpen && !drawerOpen) {
            Box(Modifier.fillMaxSize().clickable { /* dispatchKeyEvent 处理，触屏用户通过方向键/MENU 唤起 */ })
        }
    }
}

// ============================================================================
// 直播版 TvProgressBar —— 底部进度条 + 标题 + 直播时长
// ============================================================================

@Composable
private fun LiveProgressBar(
    title: String,
    sourceName: String,
    elapsed: String,
    playing: Boolean,
    buffering: String?
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    1f to Color.Black.copy(alpha = 0.82f)
                )
            )
            .padding(start = 56.dp, end = 56.dp, top = 40.dp, bottom = 34.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 第一行：频道名 + 源  ·  直播时长
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (sourceName.isNotBlank()) {
                    Text(
                        sourceName,
                        color = Color.White.copy(alpha = 0.55f),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
            // 直播时长 pill
            Box(
                Modifier
                    .clip(Radius.Pill)
                    .background(Color.White.copy(alpha = 0.14f))
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            ) {
                Text(
                    elapsed,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                )
            }
        }

        // 进度轨道：直播版用一条纯色 Pill 表示「正在直播」，没有百分比
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(Radius.Pill)
                .background(Color.White.copy(alpha = 0.26f))
        ) {
            // 已播部分：从左往右，直播一直延伸到最右
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(Radius.Pill)
                    .background(AppColors.Brand.copy(alpha = 0.85f))
            )
        }

        // 提示行：缓冲优先；否则显示操作提示
        Text(
            text = buffering
                ?: if (playing) "直播中 · MENU 功能 · ↓ 功能 · ←→ 唤出控制"
                else "已暂停 · OK 继续 · MENU 功能",
            color = if (buffering != null) AppColors.Brand else Color.White.copy(alpha = 0.6f),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (buffering != null) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

// ============================================================================
// 直播版 TvFunctionPanel —— 一级按钮行（没有二级菜单）
// ============================================================================

@Composable
private fun LiveFunctionPanel(
    channelName: String,
    playing: Boolean,
    onPrev: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onOpenDrawer: () -> Unit,
    onClose: () -> Unit
) {
    val firstChipFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { firstChipFocus.requestFocus() }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.35f to Color.Black.copy(alpha = 0.88f),
                    1f to Color.Black.copy(alpha = 0.96f)
                )
            )
            .padding(start = 56.dp, end = 56.dp, top = 46.dp, bottom = 30.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 当前频道名（和 TvFunctionPanel 一样，顶一行小字）
        Text(
            channelName,
            color = Color.White.copy(alpha = 0.7f),
            style = MaterialTheme.typography.labelMedium
        )

        // 一级按钮行
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LiveChip("上一频道", focusRequester = firstChipFocus, onClick = onPrev)
            LiveChip(if (playing) "暂停" else "播放", onClick = onTogglePlay)
            LiveChip("下一频道", onClick = onNext)
            LiveChip("节目单", onClick = onOpenDrawer)
            LiveChip("返回", onClick = onClose)
        }
    }
}

@Composable
private fun LiveChip(
    label: String,
    selected: Boolean = false,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val bg = when {
        selected -> AppColors.Brand
        focused -> AppColors.SurfaceRaise
        else -> Color.White.copy(alpha = 0.06f)
    }
    val borderColor = when {
        selected -> AppColors.Brand
        focused -> AppColors.FocusRing
        else -> Color.White.copy(alpha = 0.1f)
    }
    Box(
        Modifier
            .clip(Radius.Md)
            .background(bg)
            .border(1.dp, borderColor, Radius.Md)
            .focusable(interactionSource = interaction)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clickable(indication = null, interactionSource = interaction, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 11.dp)
    ) {
        Text(
            label,
            color = when {
                selected -> AppColors.OnBrand
                focused -> Color.White
                else -> Color.White.copy(alpha = 0.82f)
            },
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium
        )
    }
}
