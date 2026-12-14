package com.chen.doudoutv.ui.tv.nf

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateRectAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.chen.doudoutv.core.LiveSourcePrefs
import com.chen.doudoutv.data.live.LiveRepository
import com.chen.doudoutv.player.LivePlayerSession
import com.chen.doudoutv.ui.theme.AppColors
import com.chen.doudoutv.ui.theme.Edge
import com.chen.doudoutv.ui.theme.Radius
import com.chen.doudoutv.ui.theme.TvText
import com.chen.doudoutv.ui.components.ShimmerBox
import com.chen.doudoutv.ui.tv.tvClaimFocusOnEnter
import com.chen.doudoutv.ui.tv.tvFocusRing

import com.fongmi.android.tv.bean.Group
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * TV 端直播首页（直播页高级质感方案）。
 *
 * 进入页面默认以页内小窗起播（16:9，内容区左上），右侧 30% 常驻频道栏；
 * 播放器右下角提供明确的「全屏」焦点按钮，按 OK 后容器平滑放大至全屏，
 * 同一 [LivePlayerSession] 实例承接两种形态，不重新拉流。
 *
 * 视觉层级：节目名（Title 级）→ 频道名（Section 级）→ 元信息（Meta 级）→ 键位提示（Muted 级），
 * 全屏只用白系一条轴拉开层级，品牌色只留给「正在播放」和可操作元素。
 *
 * 遥控器交互：
 *   - 小窗：焦点默认落在频道列表；全屏按钮是独立焦点点；
 *   - 全屏：顶栏隐藏；OK / ↑ 唤出信息层，↓ / MENU 呼出功能面板；
 *   - BACK 先收功能面板、再收信息层、再收频道抽屉、最后退出全屏。
 */
@UnstableApi
@Composable
fun LiveScreen(
    onTab: (NfTab) -> Unit,
    onSources: () -> Unit,
    onSettings: () -> Unit,
    vm: com.chen.doudoutv.ui.LibraryViewModel
) {
    val context = LocalContext.current
    val activity = context as ComponentActivity
    val shell = LocalNfShell.current
    val chrome = remember(shell) { shell?.chrome }

    // 【重要】FongMi 的 Live.equals() 只比较 name（Live.java:379-384），而 LiveRepository.parse
    // 建的是 Live("Custom", url)，name 恒为 "Custom"：
    //   · mutableStateOf 默认用结构相等策略 → 换源时 live = parsed 会被判定为「没变」而丢弃写入，
    //     重组不触发，界面继续显示上一个源的频道（症状：切换源后还播旧的，必须重进页面才对）；
    //   · remember(live) 的 key 同样走 equals → 缓存永不失效。
    // 这里改用引用相等（referentialEqualityPolicy），并额外用 liveEpoch 做 remember 的 key，
    // 保证「换源」永远能穿透到 UI。
    var live by remember { mutableStateOf<com.fongmi.android.tv.bean.Live?>(null, referentialEqualityPolicy()) }
    /** 每次解析出新 Live 自增：作为 remember 的 key，绕开 Live.equals 只比 name 的坑 */
    var liveEpoch by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var sourceName by remember { mutableStateOf("") }
    var sourceUrl by remember { mutableStateOf("") }
    var reloadTick by remember { mutableIntStateOf(0) }
    /** 直播源切换选择器（替代原配置管理弹窗：直接列源、点选即切） */
    var showPicker by remember { mutableStateOf(false) }
    var pickerSources by remember { mutableStateOf<List<LiveSourcePrefs.LiveSource>>(emptyList()) }

    /** 当前播放索引（决定播放器画面与列表「正在播放」标识） */
    var playingGroup by remember { mutableIntStateOf(0) }
    var playingChannel by remember { mutableIntStateOf(0) }
    /** 频道列表正在浏览的分组；与播放分组解耦，避免 Tab 切换打断播放 */
    var browseGroup by remember { mutableIntStateOf(0) }
    /** 退出全屏时自增：频道列表据此把焦点送到正在播放的那一条 */
    var playingFocusTick by remember { mutableIntStateOf(0) }

    /** 全屏换台 OSD：playAt 每次换台自增（连按时刷新内容并重置淡出计时） */
    var osdTick by remember { mutableIntStateOf(0) }
    /** 换台 OSD 是否可见：osdTick 驱动浮现，2s 后自动淡出 */
    var osdVisible by remember { mutableStateOf(false) }

    /** 双形态 */
    var fullscreen by remember { mutableStateOf(false) }
    /** 全屏时频道浮层是否展开（小窗时侧栏常驻） */
    var drawerOpen by remember { mutableStateOf(false) }
    /**
     * 全屏两层控制（对齐点播 TvPlayerActivity）：
     * overlayVisible = 进度/信息层；toolbarOpen = MENU 呼出的功能面板层。
     */
    var overlayVisible by remember { mutableStateOf(true) }
    var toolbarOpen by remember { mutableStateOf(false) }

    /** 播放状态 */
    var buffering by remember { mutableStateOf(true) }
    var playing by remember { mutableStateOf(false) }
    var playError by remember { mutableStateOf<String?>(null) }
    var elapsedSec by remember { mutableIntStateOf(0) }

    // ---------- PlayerManager 生命周期：跟 LiveScreen Composable 绑定 ----------
    // 声明提到源解析之前：换源成功后要在 LaunchedEffect 里直接 session.play 起播首频道
    val session = remember { LivePlayerSession(activity.lifecycleScope) { msg -> playError = msg } }
    val exoPlayer: ExoPlayer = remember(session) {
        session.attach { b, p ->
            buffering = b; playing = p; if (b) playError = null
            // 选台成功（真正起播）后自动收起全屏频道抽屉：抽屉只承担「选台」，
            // 选完就让位给画面；换台失败时抽屉保持展开方便继续选（BACK 手动收起不变）
            if (p && fullscreen && drawerOpen) drawerOpen = false
        }
    }

    // ---------- 直播源解析 ----------
    LaunchedEffect(reloadTick) {
        // 只认用户亲手配的源：来源页 LIVE 来源 + 自定义源。
        // TVBox 自动发现的直播源一律不用（质量不可控，之前还会卡住整个初始化链路）。
        val customs = LiveSourcePrefs.customSources(context)
        val pageLives = runCatching {
            withContext(Dispatchers.IO) { vm.liveSourceUrls() }
        }.getOrNull().orEmpty()
        val explicit = pageLives + customs.map { it.name to it.url }

        val remembered = LiveSourcePrefs.current(context)
        val chosen = if (remembered.url.isNotBlank()) {
            remembered.name to remembered.url
        } else {
            explicit.firstOrNull()
        }

        if (chosen == null) {
            // 什么都没配：空态引导去来源页录入
            live = null; loading = false; error = null
            sourceName = ""; sourceUrl = ""
            return@LaunchedEffect
        }
        sourceName = chosen.first
        sourceUrl = chosen.second
        loading = true; error = null
        // 带超时解析：失效地址 OkHttp 要 30s 才超时，15s 没起来直接降级
        val parsed = withTimeoutOrNull(8_000) {
            runCatching { LiveRepository.parse(chosen.second) }.getOrNull()
        }
        if (parsed != null) {
            live = parsed; loading = false
            liveEpoch++
            val newGroups = parsed.groups.filter { it.channel.isNotEmpty() }
            playingGroup = 0; playingChannel = 0; browseGroup = 0
            elapsedSec = 0; playError = null
            if (reloadTick > 0 && newGroups.isNotEmpty()) {
                val first = newGroups[0].channel[0]
                buffering = true
                session.play(first)
            }
        } else {
            // 降级：解析失败 / 超时 → 报错并自动弹出源选择列表，用户手动切到可用源
            live = null; loading = false
            error = "「${chosen.first}」加载失败"
            showPicker = true
        }
    }

    // key 用 liveEpoch（每次解析自增），不用 live 本身 —— Live.equals 只比 name（恒为 "Custom"），
    // 用 live 当 key 会让缓存永不失效，换源后频道列表还停留在旧源的数据上。
    val groups = remember(liveEpoch) { live?.groups?.filter { it.channel.isNotEmpty() } ?: emptyList() }

    // 已直播计时（playing 时每秒 +1，非 playing 自动停止）
    DisposableEffect(playing) {
        if (!playing) { elapsedSec = 0; onDispose {} } else {
            val job = activity.lifecycleScope.launch {
                while (true) { delay(1000); if (session.player?.isPlaying == true) elapsedSec++ }
            }
            onDispose { job.cancel() }
        }
    }

    // Activity 后台 / 前台：切后台 pause，回前台恢复
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _: LifecycleOwner, event: Lifecycle.Event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> session.setPlaying(false)
                Lifecycle.Event.ON_RESUME -> session.setPlaying(true)
                else -> Unit
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose {
            activity.lifecycle.removeObserver(observer)
            session.release()
        }
    }

    // 切到其他 tab：暂停当前播放（避免后台继续拉流）
    val navFocus = chrome?.navFocused ?: false
    LaunchedEffect(navFocus) {
        if (navFocus) session.setPlaying(false)
        else session.setPlaying(true)
    }

    // 焦点器
    val listRequester = remember { FocusRequester() }
    val fsRequester = remember { FocusRequester() }
    val drawerRequester = remember { FocusRequester() }
    val belowFocus = if (fullscreen) null else listRequester

    // ---------- 入口接焦（规范 R7）----------
    // 直播页原先完全没接这套入口接焦：上一屏销毁时焦点被 Compose 兜底到树里第一颗可聚焦元件
    // （导航条最左边的「首页」tab），于是「已进入直播模块，焦点框却还停在首页」。
    // 与「我的」等页同一范式：点导航条 tab 进来的，焦点留在本页那颗 tab 上（NfTabSwitch 标记），
    // 什么时候进内容由用户按 ↓ 决定；其余进入路径（冷启动直达、从来源页/设置页返回）
    // 把焦点交给频道列表首行，空态则交给空态里的操作按钮（两者都绑在 listRequester 上）。
    // tick 带上 loading / error / 频道数：解析完成、空态切换后重新接一次，避免「抢焦时列表还没挂上」空转。
    val viaTab = remember { NfTabSwitch.consume(NfTab.Live) }
    tvClaimFocusOnEnter(
        tick = listOf(loading, error, groups.size),
        anchorsProvider = {
            val tabAnchor = chrome?.tabOf(NfTab.Live)
            if (viaTab && tabAnchor != null) listOf(tabAnchor) else listOf(listRequester)
        }
    )

    // 顶栏显隐：全屏时隐藏
    val navVisible = !fullscreen

    // ---------- 切频道起播 ----------
    fun playAt(groupIdx: Int, chIdx: Int) {
        val channel = groups.getOrNull(groupIdx)?.channel?.getOrNull(chIdx) ?: return
        playingGroup = groupIdx; playingChannel = chIdx; browseGroup = groupIdx
        elapsedSec = 0; playError = null; buffering = true
        session.play(channel)
        // 驱动全屏换台 OSD：osdTick 变化会重启下方计时（连按换台 = 刷新内容 + 重置计时）
        osdTick++
    }

    // ---------- 全屏状态机 ----------
    fun enterFullscreen() { fullscreen = true; drawerOpen = false; overlayVisible = true; toolbarOpen = false }
    // 退出全屏：分类条回到正在播放的那一组，并通知频道列表把焦点送回去
    fun exitFullscreen() {
        fullscreen = false; drawerOpen = false; toolbarOpen = false
        browseGroup = playingGroup
        playingFocusTick++
    }
    fun toggleDrawer() { drawerOpen = !drawerOpen }

    // TV 端窗口本身就是边到边（没有系统状态栏/导航栏），全屏与小窗只由页面内部布局完成。
    // 之前每次切换都去改 Activity 的 requestedOrientation（横屏 ↔ 未指定）和
    // setDecorFitsSystemWindows：窗口要重新测量布局、PlayerView 的 Surface 要重新贴图，
    // 切换瞬间就会黑一帧 —— 这是切换时「黑一下闪一下」的来源，和 debug / release 无关。
    // 这里不再触碰窗口级参数。

    // 进度层 10s 自动收起（点播同款节奏）；功能栏展开时保持常显，由 BACK 统一收起
    LaunchedEffect(fullscreen, overlayVisible, toolbarOpen) {
        if (fullscreen && overlayVisible && !toolbarOpen) {
            delay(10_000)
            overlayVisible = false
        }
    }

    // 换台 OSD：浮现 2s 后自动淡出；osdTick 变化即重启本协程（连按换台只刷新内容、重置计时）
    LaunchedEffect(osdTick) {
        if (osdTick <= 0) return@LaunchedEffect
        osdVisible = true
        delay(2000)
        osdVisible = false
    }

    // ---------- Back 键分层 ----------
    // 全屏：频道浮层 → 功能栏 + 时间轴 → 退出全屏（退出后焦点落到正在播放的频道条目）
    // 播放失败遮罩吃掉一次 BACK：先让用户关掉错误卡，再谈其他层。
    // 小屏：错误卡之外没有可消费的返回层（频道列表常驻、抽屉仅存在于全屏），
    // 不再拦截 BACK —— 交还系统，让 TvApp 的 tabStack 出栈语义生效。
    BackHandler(enabled = playError != null || fullscreen) {
        when {
            playError != null -> playError = null
            fullscreen && drawerOpen -> drawerOpen = false
            fullscreen && (toolbarOpen || overlayVisible) -> { toolbarOpen = false; overlayVisible = false }
            else -> exitFullscreen()
        }
    }

    // ---------- 渲染 ----------
    val mainContent: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize()) {
            // 不铺实心底色：NfScaffold 外壳已画 themeBackdrop 主题光晕背景，
            // 这层 AppColors.Bg 会把它整层盖掉，直播页就变成"默认白"、与分类页脱节
            Box(Modifier.fillMaxSize())

            when {
                // 首屏骨架屏：模拟小窗布局（左播放器 + 右频道面板），
                // 与 NfBrowseScreen 的 ShimmerCard 风格统一，避免全屏转圈
                loading -> LiveSkeleton(modifier = Modifier.fillMaxSize())
                error != null || live == null || groups.isEmpty() -> {
                    EmptyState(
                        icon = "📺",
                        title = when { error != null -> "加载失败"; live == null -> "还没有直播源"; else -> "暂无可播频道" },
                        desc = when {
                            error != null -> error ?: "未知错误"
                            live == null -> "按 OK 前往来源页，选择「直播源」类型录入直播链路"
                            else -> "当前直播源没有有效的频道分类，可尝试切换其他直播源"
                        },
                        // 加载失败 / 无频道：直接弹源列表让用户切到可用源；没配任何源才引导去来源页
                        actionText = if (live == null && error == null) "前往来源页录入" else "切换直播源",
                        belowFocus = belowFocus,
                        onAction = {
                            if (live == null && error == null) {
                                vm.requestAutoAddSource(); onSources()
                            } else {
                                showPicker = true
                            }
                        }
                    )
                }
                else -> LiveMainSurface(
                    groups = groups,
                    playingGroup = playingGroup,
                    playingChannel = playingChannel,
                    browseGroup = browseGroup,
                    onBrowseGroup = { browseGroup = it },
                    onSelect = { g, c -> playAt(g, c) },
                    // 小屏频道栏的确认键：首次选中即播放；对「正在播放的同一台」再按一次
                    // 直接进全屏，不再重复走一遍拉流 / 解析
                    onChannelActivate = { g, c ->
                        if (g == playingGroup && c == playingChannel) enterFullscreen()
                        else playAt(g, c)
                    },
                    onEnterFullscreen = { enterFullscreen() },
                    fullscreen = fullscreen,
                    drawerOpen = drawerOpen,
                    overlayVisible = overlayVisible,
                    toolbarOpen = toolbarOpen,
                    onShowControls = { overlayVisible = true; toolbarOpen = true },
                    onOpenDrawer = { drawerOpen = true },
                    onToggleDrawer = { toggleDrawer() },
                    onExitFullscreen = { exitFullscreen() },
                    playingFocusTick = playingFocusTick,
                    sourceName = sourceName,
                    buffering = buffering,
                    playing = playing,
                    playError = playError,
                    elapsedSec = elapsedSec,
                    showSwitchOsd = fullscreen && osdVisible,
                    navFocused = navFocus,
                    exoPlayer = exoPlayer,
                    listRequester = listRequester,
                    fsRequester = fsRequester,
                    drawerRequester = drawerRequester,
                    onOpenSourceDialog = { showPicker = true },
                    onPlayToggle = {
                        if (session.player?.isPlaying == true) session.setPlaying(false) else session.setPlaying(true)
                    }
                )
            }
        }
    }

    if (chrome != null) {
        NfScaffold(
            vm = vm,
            current = NfTab.Live,
            chrome = chrome,
            // 恒为 true：navInFlow 一旦跟随 fullscreen 变化，NfScaffold 就会在
            // 「Column 流内 / Box 直挂」两个分支间切换，content() 整棵子树被销毁重建
            // —— 播放器与它的 Surface 一起重建，切大小屏时黑屏并重新加载画面。
            // 全屏时顶栏的收起由 navVisible 的高度动画完成，播放器始终留在原位。
            navInFlow = true,
            navVisible = navVisible,
            belowFocusRequester = belowFocus,
            onTab = onTab,
            onSettings = onSettings,
            onManageSources = onSources
        ) { mainContent() }
    } else {
        mainContent()
    }

    // ---------- 直播源切换选择器（替代原配置管理弹窗：直接列源、点选即切） ----------
    LaunchedEffect(showPicker, reloadTick) {
        if (!showPicker) return@LaunchedEffect
        // 只列用户亲手配的源：自定义源 + 来源页 LIVE 来源。
        // 不加 TVBox 自动发现、不加内置测试源。
        val list = mutableListOf<LiveSourcePrefs.LiveSource>()
        list += LiveSourcePrefs.customSources(context)
        val fromPage = runCatching {
            withContext(Dispatchers.IO) { vm.liveSourceUrls() }
        }.getOrNull().orEmpty()
        list += fromPage.map { (n, u) -> LiveSourcePrefs.LiveSource(n, u) }
        pickerSources = list.distinctBy { it.url }
    }

    if (showPicker) {
        LiveSourcePicker(
            sources = pickerSources,
            currentUrl = sourceUrl,
            onPick = { s ->
                LiveSourcePrefs.saveCurrent(context, s.name, s.url)
                showPicker = false
                reloadTick++
            },
            onDismiss = { showPicker = false }
        )
    }
}

// ============================================================================
// TV 主舞台：共享布局（小窗 / 全屏）
// ============================================================================

@UnstableApi
@Composable
private fun LiveMainSurface(
    groups: List<Group>,
    playingGroup: Int, playingChannel: Int,
    browseGroup: Int, onBrowseGroup: (Int) -> Unit,
    onSelect: (Int, Int) -> Unit,
    onEnterFullscreen: () -> Unit,
    onExitFullscreen: () -> Unit,
    onToggleDrawer: () -> Unit,
    fullscreen: Boolean,
    drawerOpen: Boolean,
    overlayVisible: Boolean,
    toolbarOpen: Boolean,
    /** MENU：功能栏与时间轴同步显示 */
    onShowControls: () -> Unit,
    /** OK：呼出左侧频道选择框 */
    onOpenDrawer: () -> Unit,
    /** 小屏频道栏确认：首次播放，同一条再按进全屏 */
    onChannelActivate: (Int, Int) -> Unit,
    /** 退出全屏时自增，频道列表据此把焦点送到正在播放的那一条 */
    playingFocusTick: Int,
    sourceName: String,
    buffering: Boolean,
    playing: Boolean,
    playError: String?,
    elapsedSec: Int,
    /** 全屏换台 OSD 是否可见：换台后 2s 内为 true（由 osdTick/osdVisible 驱动） */
    showSwitchOsd: Boolean,
    navFocused: Boolean,
    exoPlayer: ExoPlayer,
    listRequester: FocusRequester,
    fsRequester: FocusRequester,
    drawerRequester: FocusRequester,
    onOpenSourceDialog: () -> Unit,
    onPlayToggle: () -> Unit
) {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val screenW = configuration.screenWidthDp.dp
    val screenH = configuration.screenHeightDp.dp

    // ---------- 几何参数（内容区 70/30 分栏；顶距对齐分类页标准） ----------
    val paddingX = 40.dp
    // navInFlow=true 时 NfScaffold 已用 Spacer(navHeight+2dp) 让出顶栏，
    // 这里再叠 navH 就会双重下移、顶栏下空出一大块 —— 只补 10dp，
    // 与 spacer 的 2dp 缝合计 12dp，正好对齐分类页分类栏与顶栏的间距标准
    val top = 10.dp
    val contentW = screenW - paddingX - paddingX           // 960dp@1080p TV content
    // 播放器与节目栏之间的呼吸间隔：两块内容贴死会显得粘连，留 20dp 缝更透气
    val gap = 20.dp
    val avail = (contentW - gap).coerceAtLeast(0.dp)
    // 播放区固定 70%、右侧节目列表栏固定 30%：不再受固定 440dp 挤压，
    // 小屏电视上左栏比例恒定，画面不会被右侧过宽挤到变形；contentW 异常为 0 时兜底非负
    val playerW = (avail * 0.70f).coerceAtLeast(0.dp)
    val panelW = (avail * 0.30f).coerceAtLeast(0.dp)
    // 节目栏底部留白：栏体不再顶到屏幕最下沿，与播放器下方的信息区形成共同的呼吸基线。
    // 用填充 + 内边距而不是手算高度：无外壳回退路径下没有 nav 让位，手算会平白少一截
    val panelBottom = 40.dp

    // 播放器严格 16:9：playerW 是内容区固定 70%，playerH 按比例算。
    // 外层 graphicsLayer 用 scaleX/scaleY 分别缩放，height 被 coerceAtLeast 撑远大于 16:9 时
    // 会导致 scaleY ≫ scaleX、画面被纵向拉伸变形（非等比 matrix 变换）。
    // 这里只封顶不保底：屏矮时才把 16:9 卡压到可用高度以内。
    //
    // 【可用高度用实际测量值，不用 screenH】流内装配时 NfScaffold 用 Spacer 让掉了顶栏
    // (navHeight+2dp)，实际内容区比整屏矮一截；再按整屏高算 playerH，播放器会盖住
    // 播放器下方的信息区。onSizeChanged 量到的才是真正能用的高度。
    var availableH by remember { mutableStateOf(screenH) }
    val descriptionH = 56.dp
    val panelTotalH = availableH - top - panelBottom
    val playerH = (playerW * 9f / 16f).coerceAtMost(panelTotalH - gap - descriptionH)

    // ---------- 动画矩形（pixel） ----------
    // 播放器容器的实际像素尺寸（不是整屏）：容器 fillMaxSize 但被 NfScaffold 让掉了顶栏，
    // 高度 = availableH < screenH。graphicsLayer 的 scaleX/scaleY 分母必须用容器实际像素，
    // 否则分母偏大 → scaleY 偏小 → 画面被纵向压缩变形（小屏最明显）。
    val containerPxW = with(density) { screenW.toPx() }
    val containerPxH = with(density) { availableH.toPx() }

    val smallPxLeft = with(density) { paddingX.toPx() }
    val smallPxTop = with(density) { top.toPx() }
    val smallPxRight = with(density) { (paddingX + playerW).toPx() }
    val smallPxBottom = with(density) { (top + playerH).toPx() }

    val targetRect: Rect = if (fullscreen) Rect(0f, 0f, containerPxW, containerPxH)
                            else Rect(smallPxLeft, smallPxTop, smallPxRight, smallPxBottom)
    // animateRectAsState 直接插值 pixel 值，graphicsLayer 直接用无需 density 转换
    // tween + LinearOutSlowInEasing：匀速缓出，GPU 可预调度
    val animRect by animateRectAsState(
        targetValue = targetRect,
        animationSpec = tween(180, easing = LinearOutSlowInEasing),
        label = "player_rect"
    )
    // 圆角不做插值，snap 直接跳目标值。连续变化的 RoundedCornerShape 会每帧重建
    // RenderNode outline，低性能 GPU（海信 E5N 等）扛不住。Rect 缩放本身已经是平滑动画，
    // 圆角在起止点切换一次就够了，视觉差异可忽略。
    val playerCorner by animateDpAsState(
        targetValue = if (fullscreen) 0.dp else 20.dp,
        animationSpec = snap(),
        label = "player_corner"
    )

    val elapsedText = "%02d:%02d:%02d".format(elapsedSec / 3600, (elapsedSec / 60) % 60, elapsedSec % 60)
    val currentCh = groups.getOrNull(playingGroup)?.channel?.getOrNull(playingChannel)
    val currentGroupName = groups.getOrNull(playingGroup)?.name ?: ""

    Box(
        Modifier
            .fillMaxSize()
            // 量真实可用高度（已扣掉 NfScaffold 让出的顶栏），供 playerH 计算，
            // 避免按整屏高算出过大的播放器把下方信息区挤出容器
            .onSizeChanged { availableH = with(density) { it.height.toDp() } }
    ) {

        // ========== 播放器共享容器 ==========
        // 核心优化：PlayerView 永远 fillMaxSize（全屏），surface 固定为全屏 buffer。
        // 所有大小/位置/圆角变化由 graphicsLayer 的 GPU matrix 变换完成，
        // 完全不触发 SurfaceView surface 重建、MediaCodec 重启、Canvas saveLayer。
        // TV 低性能盒子（Amlogic S905x / RK3568 等）surface 重建需 30-80ms，
        // 是卡顿的根因；graphicsLayer 变换由 SurfaceFlinger 在 GPU 端纯 matrix 运算，<1ms。
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    // 左上角为 pivot（TransformOrigin 以左上角为 (0,0)）：
                    // translation 直接把视觉左上角送到 animRect.left/top，
                    // scaleX/scaleY 精确缩放到 animRect 的宽高，不做 minOf 等比！
                    // animRect 本身就是 target 矩形，直接对应到像素尺寸：
                    //   visual_width  = fullW * scaleX = fullW * (animW / fullW) = animW
                    //   visual_height = fullH * scaleY = fullH * (animH / fullH) = animH
                    // 用 minOf 会在手机竖屏 TV 模式（screen 9:16 vs player 16:9）
                    // 下让宽度被高度比锁死，播放器变成 221dp 宽的细长条。
                    transformOrigin = TransformOrigin(0f, 0f)
                    translationX = animRect.left
                    translationY = animRect.top
                    val animW = animRect.right - animRect.left
                    val animH = animRect.bottom - animRect.top
                    // 分母用容器实际像素（containerPxW/H），不是整屏：容器已被顶栏让掉一截，
                    // 用整屏做分母会算出偏小的 scale → 画面被压扁（纵向变形）
                    scaleX = animW / containerPxW
                    scaleY = animH / containerPxH
                    clip = true
                    shape = RoundedCornerShape(playerCorner)
                }
                .then(
                    if (!fullscreen) Modifier.border(1.dp, Color.White.copy(alpha = 0.12f), Radius.Lg)
                    else Modifier
                )
                .background(Color.Black)
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        useController = false
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                        setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                        // 反射把内部 SurfaceView 换成 TextureView。PlayerView 没有公开 API 切 surface 类型
                        // （SURFACE_TYPE_TEXTURE_VIEW=2 是 private 常量），这里手动替换 contentFrame 里的
                        // SurfaceView + 更新 surfaceView 字段。必须在 setPlayer 之前完成，否则 player 绑的
                        // 还是旧 SurfaceView 的 surface，graphicsLayer 的 GPU matrix 变换就白做了。
                        swapSurfaceToTextureView()
                        this.player = exoPlayer
                    }
                },
                // TV 端只有这一个 PlayerView，没有第二个抢 surface，player 引用不变时无需重绑
                update = { pv -> if (pv.player !== exoPlayer) pv.player = exoPlayer }
            )

            // ---------- 小窗态：画面左上角 LIVE 标识 + 频道名 ----------
            // 全屏时这层信息由顶部信息层承担，避免同一条信息出现两次
            if (!fullscreen) {
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(16.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.34f))
                        .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(50))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).clip(RoundedCornerShape(50)).background(AppColors.Ok))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "LIVE",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                        if (currentCh?.name?.isNotBlank() == true) {
                            Spacer(Modifier.width(10.dp))
                            Text(
                                currentCh.name,
                                color = Color.White.copy(alpha = 0.92f),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // 全屏 scrim 与两层控制（对齐点播：进度层 overlayVisible + MENU 功能面板 toolbarOpen）
            if (fullscreen) {
                // ---------- 按键层：全屏且未展开抽屉/面板时捕获遥控器按键 ----------
                val keyInteraction = remember { MutableInteractionSource() }
                val keyRequester = remember { FocusRequester() }
                Box(
                    Modifier
                        .fillMaxSize()
                        .focusable(interactionSource = keyInteraction)
                        .focusRequester(keyRequester)
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (event.key) {
                                // MENU：功能栏与时间轴同步显示（不在这里做收起，收起统一走 BACK）
                                Key.Menu -> {
                                    onShowControls(); true
                                }
                                // ↑ / ↓：只换上下频道，不再用 ↓ 呼出功能栏
                                Key.DirectionUp -> {
                                    onSelect(playingGroup, (playingChannel - 1).coerceAtLeast(0))
                                    true
                                }
                                Key.DirectionDown -> {
                                    val last = (groups.getOrNull(playingGroup)?.channel?.size ?: 1) - 1
                                    onSelect(playingGroup, (playingChannel + 1).coerceAtMost(last))
                                    true
                                }
                                // OK：呼出左侧频道选择框
                                Key.DirectionCenter, Key.Enter -> {
                                    onOpenDrawer(); true
                                }
                                else -> false
                            }
                        }
                ) {
                    LaunchedEffect(keyRequester, toolbarOpen, drawerOpen) {
                        if (!toolbarOpen && !drawerOpen) runCatching { keyRequester.requestFocus() }
                    }
                }

                // 顶栏信息（点播 TvProgressBar 标题层样式）；MENU 时与功能栏同步显示
                AnimatedVisibility(
                    visible = overlayVisible,
                    enter = fadeIn(), exit = fadeOut(),
                    modifier = Modifier.align(Alignment.TopCenter)
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.55f), 1f to Color.Transparent))
                            .padding(horizontal = 44.dp, vertical = 18.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(currentCh?.name ?: "", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(10.dp))
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(AppColors.Ok.copy(alpha = 0.22f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(5.dp).clip(RoundedCornerShape(50)).background(AppColors.Ok))
                                    Spacer(Modifier.width(6.dp))
                                    Text(currentGroupName, color = Color.White, fontSize = 14.sp)
                                }
                            }
                            if (sourceName.isNotBlank()) {
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    sourceName,
                                    color = Color.White.copy(alpha = 0.55f),
                                    fontSize = 14.sp,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // ---------- 底部控制层：时间轴 + 功能栏（垂直排列，一体显示） ----------
                // 与手机端一致：时间轴在上，功能栏紧贴其下，中间不再夹任何说明文字，
                // 两块共用一个容器、一层渐变与内边距，整体更紧凑。
                AnimatedVisibility(
                    visible = overlayVisible || toolbarOpen,
                    enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
                    exit = fadeOut() + slideOutVertically(targetOffsetY = { it }),
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.85f)))
                            .padding(start = 44.dp, end = 44.dp, top = 24.dp, bottom = 34.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (overlayVisible) {
                                // 直播条：品牌色实条延伸全宽（无进度概念，替代点播 SeekBar）
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("直播", color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp)
                                    Spacer(Modifier.width(10.dp))
                                    Box(
                                        Modifier
                                            .weight(1f)
                                            .height(4.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(Color.White.copy(alpha = 0.16f))
                                    ) {
                                        Box(
                                            Modifier
                                                .fillMaxWidth()
                                                .height(4.dp)
                                                .clip(RoundedCornerShape(2.dp))
                                                .background(AppColors.Brand)
                                        )
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(Color.White.copy(alpha = 0.14f))
                                            .padding(horizontal = 10.dp, vertical = 3.dp)
                                    ) {
                                        Text(elapsedText, color = Color.White, fontSize = 14.sp, fontFamily = FontFamily.Monospace)
                                    }
                                }
                            }
                            if (toolbarOpen) {
                                val toolbarRequester = remember { FocusRequester() }
                                LaunchedEffect(Unit) { delay(250); runCatching { toolbarRequester.requestFocus() } }
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    LiveTvChip(
                                        label = if (playing) "暂停" else "播放",
                                        onClick = onPlayToggle,
                                        requester = toolbarRequester
                                    )
                                    LiveTvChip(
                                        label = "上一台",
                                        onClick = { onSelect(playingGroup, (playingChannel - 1).coerceAtLeast(0)) }
                                    )
                                    LiveTvChip(
                                        label = "下一台",
                                        onClick = {
                                            val max = (groups.getOrNull(playingGroup)?.channel?.size ?: 1) - 1
                                            onSelect(playingGroup, (playingChannel + 1).coerceAtMost(max))
                                        }
                                    )
                                    LiveTvChip(
                                        label = "频道",
                                        onClick = { onToggleDrawer() }
                                    )
                                    LiveTvChip(label = "直播源", onClick = { onOpenSourceDialog() })
                                }
                            }
                        }
                    }
                }
            }

            // ---------- 全屏换台 OSD ----------
            // ↑ / ↓ 换台与抽屉选台后的即时反馈：屏幕底部浮现频道信息 pill，
            // 2s 自动淡出（osdTick 驱动，连按换台只刷新内容并重置计时）。
            // 纯展示层：无 focusable / clickable，不参与焦点竞争；样式沿用小窗 LIVE 胶囊同款。
            AnimatedVisibility(
                visible = showSwitchOsd,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                // EPG 节目名能拿到且与频道名不同才一并展示（getShow 为空时回落到 name，去重）
                val osdShow = currentCh?.show
                    .orEmpty()
                    .takeIf { it.isNotBlank() && it != currentCh?.name }
                    .orEmpty()
                Box(
                    Modifier
                        .padding(bottom = 96.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(50))
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val osdNumber = currentCh?.number.orEmpty()
                        if (osdNumber.isNotBlank()) {
                            Text(
                                osdNumber,
                                color = AppColors.Brand,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            currentCh?.name ?: "",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        if (osdShow.isNotBlank()) {
                            Spacer(Modifier.width(10.dp))
                            Text(
                                osdShow,
                                color = Color.White.copy(alpha = 0.6f),
                                fontSize = 14.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // 加载中：失败卡出现后立即让位，两层文字不再叠在一起
            AnimatedVisibility(
                visible = buffering && !playing && playError == null,
                enter = fadeIn(), exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        androidx.compose.material3.CircularProgressIndicator(color = AppColors.Brand, modifier = Modifier.size(32.dp))
                        Text("正在接入直播源", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text("频道列表仍可操作", color = Color.White.copy(alpha = 0.55f), fontSize = 14.sp)
                    }
                }
            }
            // 播放失败：纯文字提示，不提供任何操作按钮、也不抢焦点 ——
            // 用户直接按 OK 留在频道栏另选一台即可（小屏再按一次同一台还能直接进全屏）
            AnimatedVisibility(
                visible = playError != null,
                enter = fadeIn(), exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                LiveErrorOverlay(
                    message = playError ?: "可切换其他频道或检查直播源"
                )
            }

            // ---------- 小窗态：右下角播放 / 全屏控制 ----------
            // 放在画面容器的兄弟层而不是子层：PlayerView 会抢走内部焦点，
            // 按钮塞进画面里就再也拿不到焦点。定位仍跟随动画矩形，全屏动画中不错位
            if (!fullscreen) {
                // 小窗控制按钮的左右落点全部显式交棒（规范 R1 / R8）。
                // 原来只在 Row 上挂 focusProperties { right = listRequester }：列表首行在 Lazy 容器里，
                // requestFocus 一失败，focusProperties 就把 Right 判成「无路可走」并吃掉按键 ——
                // 用户看到的就是「焦点在暂停 / 全屏按钮上按 → 没反应」；Left 则落到默认几何搜索，
                // 一圈找下来跳去顶栏。改由 nfFocusRoute 延后一帧交棒，两个方向都有确定落点。
                val playRequester = remember { FocusRequester() }
                Row(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        icon = if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (playing) "暂停" else "播放",
                        onClick = onPlayToggle,
                        requester = playRequester,
                        // 按钮组最左一颗：向左到头，别把焦点甩到顶栏
                        modifier = Modifier.nfFocusRoute(
                            left = FocusRequester.Cancel,
                            right = fsRequester
                        )
                    )
                    FullscreenButton(
                        requester = fsRequester,
                        onClick = onEnterFullscreen,
                        modifier = Modifier.nfFocusRoute(
                            left = playRequester,
                            right = listRequester
                        )
                    )
                }
            }
        }

        // ========== 小窗形态：左侧 Column(player+描述) + 右侧常驻侧栏 ==========
        if (!fullscreen) {
            // 左侧整体容器：总高度 = panelTotalH = screenH - top - panelBottom（与右侧栏一致）。
            // player 占位 Box 用精确的 playerH，与 graphicsLayer 的 targetRect 尺寸完全一致，
            // 动画结束后画面正好落在这个 Box 上（视觉上和正常布局没有区别）。
            // 描述区固定 56dp，紧跟 player 下方，gap=20dp，底边对齐 panelBottom。
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(start = paddingX, top = top, bottom = panelBottom)
                    .width(playerW)
                    .fillMaxHeight()
            ) {
                Column(Modifier.fillMaxSize()) {
                    // player 占位 Box：高度精确 = playerH，与 graphicsLayer targetRect 一致。
                    // 不渲染 PlayerView——PlayerView 始终在主 player Box（fillMaxSize + graphicsLayer）里。
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(playerH)
                    )

                    Spacer(Modifier.height(gap))

                    // 信息区三段式：节目名（Title）→ 播放状态（Body）→ 已直播时长（Meta）。
                    // 【不要用 weight(1f)】流内装配时 NfScaffold 已让掉顶栏 navHeight+2dp，
                    // 可用高度比整屏少一截；再按 weight 分剩余空间，一旦余量为负，
                    // info 区高度直接被压成 0 → 播放器下方什么都看不见。
                    // 设计图里信息区是紧跟播放器下方的固定高度块，wrap content 即可，
                    // 顺带消除播放器与信息区之间的大片空白。
                    Column(Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                currentCh?.name ?: "",
                                color = TvText.Title,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                            if (currentGroupName.isNotBlank()) {
                                Spacer(Modifier.width(10.dp))
                                Box(
                                    Modifier
                                        .clip(Radius.Sm)
                                        .background(AppColors.Brand.copy(alpha = 0.16f))
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Text(currentGroupName, color = AppColors.Brand, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (playing) {
                                Box(Modifier.size(6.dp).clip(RoundedCornerShape(50)).background(AppColors.Ok))
                                Spacer(Modifier.width(6.dp))
                                Text("直播中", color = TvText.Body, fontSize = 14.sp)
                            } else {
                                Text(
                                    if (buffering) "缓冲中…" else "已暂停",
                                    color = TvText.Body,
                                    fontSize = 14.sp
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Text("已直播", color = TvText.Meta, fontSize = 14.sp)
                            Spacer(Modifier.width(6.dp))
                            Text(elapsedText, color = TvText.Meta, fontSize = 14.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }

            // 右侧常驻频道栏（小窗形态）
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = paddingX, top = top, bottom = panelBottom)
                    .width(panelW)
                    .fillMaxHeight()
                    // 从频道列表按 ← 直接聚焦到播放器右下的全屏按钮（焦点连线的另一端）
                    .focusProperties { left = fsRequester }
            ) {
                ChannelPanel(
                    groups = groups,
                    browseGroup = browseGroup,
                    playingGroup = playingGroup,
                    playingChannel = playingChannel,
                    sourceName = sourceName,
                    onBrowseGroup = onBrowseGroup,
                    // 小屏：首次 OK 播放，对正在播放的同一条再按 OK 进全屏
                    onSelect = onChannelActivate,
                    drawerMode = false,
                    panelRequester = listRequester,
                    onOpenSourceDialog = onOpenSourceDialog,
                    onToggleDrawer = onToggleDrawer,
                    collapsible = false,
                    drawerOpen = false,
                    playingFocusTick = playingFocusTick,
                    fsRequester = fsRequester
                )
            }
        }

        // ========== 全屏浮层：左侧频道选择框（垂直居中） ==========
        // 全屏按 OK 呼出。贴左侧、上下留等量边距（= 垂直居中），
        // 宽度按大屏取 420dp；背景 60% 透出画面，不切断直播的临场感。
        AnimatedVisibility(
            visible = fullscreen && drawerOpen,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 28.dp, top = 28.dp, bottom = 28.dp)
                // 宽度按屏宽取三成并封顶：默认分支下 420dp 在 960dp 宽的屏上显得过宽，
                // 收窄后只占左侧一条，露出更多直播画面
                .width((screenW * 0.30f).coerceIn(280.dp, 340.dp))
                .fillMaxHeight()
        ) {
            ChannelPanel(
                groups = groups,
                browseGroup = browseGroup,
                playingGroup = playingGroup,
                playingChannel = playingChannel,
                sourceName = sourceName,
                onBrowseGroup = onBrowseGroup,
                // 选台成功（真正起播）后自动收起抽屉；BACK 仍可手动收起
                onSelect = onSelect,
                drawerMode = true,
                panelRequester = drawerRequester,
                onOpenSourceDialog = onOpenSourceDialog,
                onToggleDrawer = onToggleDrawer,
                collapsible = true,
                drawerOpen = true,
                playingFocusTick = playingFocusTick,
                fsRequester = FocusRequester.Cancel  // 全屏浮层左侧是播放器画面，按 ← 拦一下不动
            )
        }
    }
}

// ============================================================================
// 共用子组件
// ============================================================================

/** 全屏按钮（播放器右下，TV 焦点按钮） */
@Composable
private fun FullscreenButton(
    requester: FocusRequester,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier
            .clip(Radius.Md)
            .background(
                if (focused) AppColors.Brand
                else Color.White.copy(alpha = 0.12f)
            )
            .then(
                if (focused) Modifier
                else Modifier.border(1.dp, Color.White.copy(alpha = 0.22f), Radius.Md)
            )
            .scale(if (focused) 1.045f else 1f)
            .tvFocusRing(focused, 12.dp)
            .focusRequester(requester)
            .clickable(indication = null, interactionSource = interaction) { onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "全屏",
                color = if (focused) AppColors.OnBrand else Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            androidx.compose.material3.Icon(
                imageVector = Icons.Filled.Fullscreen,
                contentDescription = null,
                tint = if (focused) AppColors.OnBrand else Color.White.copy(alpha = 0.85f),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

/** 播放 / 暂停图标按钮（播放器右下，TV 焦点按钮） */
@Composable
private fun IconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    requester: FocusRequester? = null,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier
            .clip(Radius.Md)
            .background(if (focused) AppColors.Brand else Color.White.copy(alpha = 0.12f))
            .then(
                if (focused) Modifier
                else Modifier.border(1.dp, Color.White.copy(alpha = 0.22f), Radius.Md)
            )
            .scale(if (focused) 1.045f else 1f)
            .tvFocusRing(focused, 12.dp)
            .then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
            .clickable(indication = null, interactionSource = interaction) { onClick() }
            .size(36.dp),
        contentAlignment = Alignment.Center
    ) {
        androidx.compose.material3.Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (focused) AppColors.OnBrand else Color.White,
            modifier = Modifier.size(18.dp)
        )
    }
}

/**
 * 播放失败卡：图标 + 标题 + 说明，纯文字提示。
 *
 * 全屏 / 小屏统一：不给「重新加载 / 切换直播源」按钮，也不抢焦点 ——
 * 失败的退路是「在频道栏换一台」，而不是反复重拉同一条失效线路。
 * 需要换源时，频道栏顶部本身就是直播源入口。
 */
@Composable
private fun LiveErrorOverlay(message: String) {
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.62f)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(Radius.Md)
                    .background(AppColors.Danger.copy(alpha = 0.14f))
                    .border(1.dp, AppColors.Danger.copy(alpha = 0.32f), Radius.Md),
                contentAlignment = Alignment.Center
            ) {
                androidx.compose.material3.Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    tint = AppColors.Danger,
                    modifier = Modifier.size(28.dp)
                )
            }
            Text(
                "该频道暂时无法播放",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(message, color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp)
        }
    }
}

/**
 * 直播页首屏骨架屏：模拟小窗布局（左播放器 + 右频道面板）。
 * 与 NfBrowseScreen 的 ShimmerCard 风格统一——ShimmerBox 带 shimmer 光扫。
 */
@Composable
private fun LiveSkeleton(modifier: Modifier = Modifier) {
    // 实测可用高度（已扣掉 NfScaffold 让出的顶栏），首帧为 null 时回退整屏高
    var skeletonAvailH by remember { mutableStateOf<Dp?>(null) }
    val skelDensity = LocalDensity.current
    Box(
        modifier
            // 与真实页一致：用实测可用高度（已扣掉 NfScaffold 让出的顶栏），
            // 否则骨架屏的播放器高度和真实页对不上，切换瞬间会跳一下
            .onSizeChanged { size ->
                skeletonAvailH = with(skelDensity) { size.height.toDp() }
            }
    ) {
        val screenW = LocalConfiguration.current.screenWidthDp.dp
        val screenH = LocalConfiguration.current.screenHeightDp.dp
        val availH = skeletonAvailH ?: screenH
        // 与 LiveMainSurface 完全相同的几何公式
        val paddingX = 40.dp
        val top = 10.dp
        val gap = 20.dp
        val contentW = screenW - paddingX - paddingX
        val avail = (contentW - gap).coerceAtLeast(0.dp)
        val playerW = (avail * 0.70f).coerceAtLeast(0.dp)
        val panelW = (avail * 0.30f).coerceAtLeast(0.dp)
        val panelBottom = 40.dp
        val descriptionH = 56.dp
        val playerH = (playerW * (9f / 16f))
            .coerceAtMost(availH - top - panelBottom - gap - descriptionH)

        // 左：播放器矩形（与真实页 playerH 完全一致）
        ShimmerBox(
            modifier = Modifier
                .padding(start = paddingX, top = top)
                .width(playerW)
                .height(playerH),
            shape = Radius.Lg
        )

        // 右：频道面板骨架（与真实页位置/尺寸完全一致）
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(end = paddingX, top = top, bottom = panelBottom)
                .width(panelW)
                .fillMaxHeight()
                .clip(Radius.Lg)
                .background(AppColors.Surface.copy(alpha = 0.40f))
                .border(1.dp, AppColors.Hairline.copy(alpha = 0.14f), Radius.Lg)
        ) {
            Column(Modifier.fillMaxSize().padding(top = 18.dp)) {
                // 源选择器占位
                ShimmerBox(
                    Modifier
                        .padding(horizontal = 24.dp, vertical = 4.dp)
                        .fillMaxWidth()
                        .height(36.dp),
                    shape = Radius.Md
                )
                // 分类 tab 横条
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, start = 24.dp, end = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    repeat(5) {
                        ShimmerBox(
                            Modifier.height(24.dp),
                            shape = Radius.Md
                        )
                    }
                }
                // 频道列表
                Column(
                    Modifier
                        .weight(1f)
                        .padding(top = 8.dp, bottom = 24.dp, start = 24.dp, end = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    repeat(8) {
                        ShimmerBox(
                            Modifier.fillMaxWidth().height(22.dp),
                            shape = Radius.Sm
                        )
                    }
                }
            }
        }
    }
}

/**
 * 共用频道面板。
 * drawerMode=true  → 全屏浮层：SurfaceHi + 圆角 + 细描边
 * drawerMode=false → 小窗常驻：跟页面 Surface 融合
 */
@Composable
private fun ChannelPanel(
    groups: List<Group>,
    browseGroup: Int,
    playingGroup: Int,
    playingChannel: Int,
    sourceName: String,
    onBrowseGroup: (Int) -> Unit,
    onSelect: (Int, Int) -> Unit,
    drawerMode: Boolean,
    panelRequester: FocusRequester,
    onOpenSourceDialog: () -> Unit,
    onToggleDrawer: () -> Unit,
    collapsible: Boolean,
    drawerOpen: Boolean,
    /** 退出全屏时自增：小屏下把焦点与滚动位置送到正在播放的那一条 */
    playingFocusTick: Int,
    /** 左侧跳转目标：ChannelPanel 内部所有可聚焦节点按 ← 统一跳到全屏按钮 */
    fsRequester: FocusRequester
) {
    // 面板本体只做纯内容 + 背景/圆角；位置和尺寸由调用方控制。
    // 小窗态：40% 半透明主题色 + 圆角描边，透出外壳光晕背景，替代原先的实心浅色块；
    // 全屏频道选择框：70% 半透明，既保证文字可读、又让直播画面透出来
    Box(
        Modifier.fillMaxSize()
            .then(
                if (drawerMode) Modifier
                    .clip(Radius.Lg)
                    .background(AppColors.SurfaceHi.copy(alpha = 0.70f))
                    .border(1.dp, AppColors.Hairline.copy(alpha = 0.14f), Radius.Lg)
                else Modifier
                    .clip(Radius.Lg)
                    .background(AppColors.Surface.copy(alpha = 0.40f))
                    .border(1.dp, AppColors.Hairline.copy(alpha = 0.14f), Radius.Lg)
            )
    ) {
        Column(
            Modifier.fillMaxSize().padding(top = 18.dp)
        ) {
            // 第一行：直播源选择框 —— 全屏浮层（drawerMode=true）不需要显示，
            // 那一层已经在左侧作为独立入口存在，避免重复 + 焦点多一环
            if (!drawerMode) {
            Row(
                Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val srcInteraction = remember { MutableInteractionSource() }
                val srcFocused by srcInteraction.collectIsFocusedAsState()
                Row(
                    Modifier
                        .weight(1f)
                        .clip(Radius.Md)
                        .background(if (srcFocused) AppColors.SurfaceRaise else AppColors.SurfaceHi.copy(alpha = 0.65f))
                        .border(1.dp, if (srcFocused) Color.Transparent else AppColors.Hairline, Radius.Md)
                        .tvFocusRing(srcFocused, 12.dp)
                        .clickable(indication = null, interactionSource = srcInteraction) { onOpenSourceDialog() }
                        .focusProperties { left = fsRequester }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(5.dp).clip(RoundedCornerShape(50)).background(AppColors.Ok))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        sourceName.ifBlank { "未配置直播源" },
                        color = TvText.Title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                    Spacer(Modifier.weight(1f))
                    Text("${groups.size} 分类", color = TvText.Muted, fontSize = 14.sp)
                    Spacer(Modifier.width(4.dp))
                    androidx.compose.material3.Icon(
                        imageVector = Icons.Filled.ExpandMore,
                        contentDescription = null,
                        tint = TvText.Muted,
                        modifier = Modifier.size(16.dp)
                    )
                }
                if (collapsible) {
                    Spacer(Modifier.width(6.dp))
                    val closeInteraction = remember { MutableInteractionSource() }
                    val closeFocused by closeInteraction.collectIsFocusedAsState()
                    Box(
                        Modifier
                            .clip(Radius.Md)
                            .background(if (closeFocused) AppColors.SurfaceRaise else Color.Transparent)
                            .border(1.dp, if (closeFocused) Color.Transparent else AppColors.Hairline, Radius.Md)
                            .tvFocusRing(closeFocused, 12.dp)
                            .clickable(indication = null, interactionSource = closeInteraction) { onToggleDrawer() }
                            .size(28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        androidx.compose.material3.Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "关闭频道列表",
                            tint = TvText.Meta,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
            } // !drawerMode 关闭第一行源选择器

            val tabState = rememberLazyListState()
            LazyRow(
                state = tabState,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    // 右缘渐隐：分类多于一行时提示「还有更多」，不再硬切在栏边
                    .fadeEdge(horizontal = true, length = 28.dp),
                contentPadding = PaddingValues(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                itemsIndexed(groups) { idx, g ->
                    val selected = idx == browseGroup
                    val interaction = remember { MutableInteractionSource() }
                    val focused by interaction.collectIsFocusedAsState()
                    Box(
                        Modifier
                            .clip(Radius.Md)
                            .background(
                                when { selected -> AppColors.Brand.copy(alpha = 0.16f)
                                        focused -> AppColors.SurfaceRaise
                                        else -> Color.Transparent }
                            )
                            .border(
                                1.dp,
                                when { selected -> AppColors.Brand.copy(alpha = 0.4f)
                                       focused -> Color.Transparent
                                       else -> Color.Transparent },
                                Radius.Md
                            )
                            .tvFocusRing(focused, 12.dp)
                            .clickable(indication = null, interactionSource = interaction) { onBrowseGroup(idx) }
                            .focusProperties { left = fsRequester }
                            .padding(horizontal = 11.dp, vertical = 5.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                g.name,
                                color = when { selected -> AppColors.Brand
                                            focused -> TvText.Title
                                            else -> TvText.Meta },
                                fontSize = 14.sp, fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(g.channel.size.toString(), color = TvText.Muted, fontSize = 14.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }

            // 频道行
            val safeBrowse = browseGroup.coerceIn(0, (groups.size - 1).coerceAtLeast(0))
            val currentGroup = groups.getOrNull(safeBrowse)
            // 全屏选择框打开：先滚到正在播放的频道，再把焦点交给它 ——
            // 不再每次从列表首项开始，用户一眼就看到「现在在放哪一台」。
            // 只以「打开」为触发条件：在框内切分类时不重跑，避免把焦点从分类条上拽走。
            val channelListState = rememberLazyListState()
            LaunchedEffect(drawerMode, drawerOpen, groups.size) {
                if (!drawerMode || !drawerOpen) return@LaunchedEffect
                if (safeBrowse == playingGroup) {
                    channelListState.scrollToItem(playingChannel.coerceAtLeast(0))
                }
                withFrameNanos { }
                if (!runCatching { panelRequester.requestFocus() }.getOrDefault(false)) {
                    delay(120)
                    runCatching { panelRequester.requestFocus() }
                }
            }
            // 从全屏退回小屏：先把列表滚到正在播放的频道，再把焦点交给它，
            // 用户回到小屏第一眼就站在当前节目上，可以直接继续操作
            LaunchedEffect(playingFocusTick) {
                if (playingFocusTick <= 0 || drawerMode) return@LaunchedEffect
                if (safeBrowse == playingGroup) {
                    channelListState.scrollToItem(playingChannel.coerceAtLeast(0))
                }
                withFrameNanos { }
                if (!runCatching { panelRequester.requestFocus() }.getOrDefault(false)) {
                    delay(100)
                    runCatching { panelRequester.requestFocus() }
                }
            }
            LazyColumn(
                state = channelListState,
                modifier = Modifier
                    // weight 而不是 fillMaxSize：面板里还有上方的源选择框与分类条，
                    // 列表只吃剩余高度，不再把整块面板撑满
                    .weight(1f)
                    // 底缘渐隐：列表在底部被切断时提示「还有更多频道」
                    .fadeEdge(horizontal = false, length = 32.dp),
                contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp, start = 24.dp, end = 24.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (currentGroup != null) {
                    itemsIndexed(currentGroup.channel) { idx, ch ->
                        val playing = safeBrowse == playingGroup && idx == playingChannel
                        // 焦点落点：当前分组优先落在正在播放的频道上；看别的分组时退回首项，
                        // 保证小窗态导航条 ↓ 始终有一条能落地的路
                        val anchorIdx = if (safeBrowse == playingGroup) playingChannel else 0
                        val requester = if (idx == anchorIdx) panelRequester else null
                        ChannelRow(
                            channel = ch,
                            playing = playing,
                            requester = requester,
                            leftRequester = fsRequester,
                            onClick = { onSelect(safeBrowse, idx) }
                        )
                    }
                }
            }
        }
    }
}

/**
 * PlayerView 没有公开 API 切换 SurfaceView ↔ TextureView（SURFACE_TYPE_TEXTURE_VIEW 是 private 常量=2）。
 * 这里通过反射替换 PlayerView 内部的 surfaceView 字段和 contentFrame 里的 View。
 *
 * 为什么要换 TextureView？SurfaceView 的 Surface 独立于 View 树，graphicsLayer 的 scale/translate/clip
 * 变换对它完全无效，系统必须做 SurfaceFlinger + RenderThread 双层合成。TextureView 在 View 树内，
 * graphicsLayer 的 GPU matrix 变换能直接生效，纯 matrix 运算 <1ms，是低性能设备上大小屏切换卡顿的根因修复。
 *
 * 焦点安全：TextureView/SurfaceView 默认都是 clickable=false、focusable=false，在 Compose 焦点系统里
 * AndroidView 整体是黑盒，内部 View 不参与 Compose 焦点链。下面显式 setClickable(false) + setOnClickListener
 * 跟 PlayerView 构造函数 (L513-514) 保持一致，防止 media3 未来版本改默认值。
 */
private fun PlayerView.swapSurfaceToTextureView() {
    try {
        val surfaceViewField = PlayerView::class.java.getDeclaredField("surfaceView")
        surfaceViewField.isAccessible = true
        val currentSurfaceView = surfaceViewField.get(this) as? View ?: return

        if (currentSurfaceView is TextureView) return

        val contentFrameField = PlayerView::class.java.getDeclaredField("contentFrame")
        contentFrameField.isAccessible = true
        val contentFrame = contentFrameField.get(this) as? ViewGroup ?: return

        // 创建 TextureView，显式对齐 PlayerView 构造函数的三项设置：
        // setLayoutParams / setOnClickListener(componentListener) / setClickable(false)
        val componentListenerField = PlayerView::class.java.getDeclaredField("componentListener")
        componentListenerField.isAccessible = true
        val componentListener = componentListenerField.get(this) as? android.view.View.OnClickListener

        val textureView = TextureView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            componentListener?.let { setOnClickListener(it) }
            setClickable(false)
        }

        contentFrame.removeView(currentSurfaceView)
        contentFrame.addView(textureView, 0)
        surfaceViewField.set(this, textureView)

        val surfaceTypeField = PlayerView::class.java.getDeclaredField("surfaceType")
        surfaceTypeField.isAccessible = true
        surfaceTypeField.setInt(this, 2) // SURFACE_TYPE_TEXTURE_VIEW

    } catch (_: Exception) { /* 反射失败降级为 SurfaceView，不影响功能 */ }
}

/**
 * 列表边缘渐隐。
 *
 * 用 Offscreen 合成层 + DstIn 做真正的 alpha 遮罩：
 * 先画内容，再用「不透明→透明」的渐变做 DstIn，保留内容里渐变不透明的部分 ——
 * 内容在边缘处逐渐变透明，露出面板底色。
 * 不能用一叠同色蒙版糊，那样只是盖住内容，边缘依旧是一条硬线。
 */
private fun Modifier.fadeEdge(horizontal: Boolean, length: Dp): Modifier {
    // Brush 闭包缓存：滚动重绘时 span 不变就直接复用上次的渐变，不再每帧重建。
    // 缓存挂在 modifier 实例的生命周期上，重组重建 modifier 时自然失效重建。
    var cachedSpan = Float.NaN
    var cachedBrush: Brush? = null
    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val span = if (horizontal) size.width else size.height
            val fade = length.toPx().coerceAtMost(span)
            if (fade <= 0f) return@drawWithContent
            val edge = span - fade
            var brush = cachedBrush
            if (brush == null || cachedSpan != span) {
                cachedSpan = span
                // 渐变两端：靠内容一侧全不透明，边缘一侧全透明
                brush = if (horizontal) {
                    Brush.horizontalGradient(
                        0f to Color.Black,
                        edge / span to Color.Black,
                        1f to Color.Transparent
                    )
                } else {
                    Brush.verticalGradient(
                        0f to Color.Black,
                        edge / span to Color.Black,
                        1f to Color.Transparent
                    )
                }
                cachedBrush = brush
            }
            // DstIn：保留已有内容中「被新绘制区域覆盖」的部分
            drawRect(brush = brush, blendMode = BlendMode.DstIn)
        }
}

/**
 * 直播源切换选择器：直接列出全部可用直播源（自定义 / 来源页 LIVE / TVBox / 内置），
 * 点选即切换生效。
 *
 * 视觉规范与「切换来源 / 线路」弹窗（NfScopeDrawer）完全一致：
 * 居中 Dialog、SurfaceHi 面板 + Radius.Lg + 1dp HairlineStrong 描边、24dp / 22dp 内边距、
 * 标题 titleLarge + 数量 labelSmall、行圆角 Radius.Md / 16dp·13dp 内边距、
 * 焦点态品牌底、选中态白 12% + 品牌色「使用中」、bodyLarge 文案。
 */
@Composable
private fun LiveSourcePicker(
    sources: List<LiveSourcePrefs.LiveSource>,
    currentUrl: String,
    onPick: (LiveSourcePrefs.LiveSource) -> Unit,
    onDismiss: () -> Unit
) {
    val firstFocus = remember { FocusRequester() }
    // 打开即抢焦：挂载顺序没保证，抢空了等一帧再补抢
    LaunchedEffect(Unit) {
        if (!runCatching { firstFocus.requestFocus() }.getOrDefault(false)) {
            withFrameNanos { }
            if (!runCatching { firstFocus.requestFocus() }.getOrDefault(false)) {
                delay(140)
                runCatching { firstFocus.requestFocus() }
            }
        }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(contentAlignment = Alignment.Center) {
            val panelWidth = (maxWidth * 0.56f).coerceIn(520.dp, 1000.dp)
            val panelHeight = (maxHeight * 0.70f).coerceAtMost(620.dp)
            Column(
                Modifier
                    .width(panelWidth)
                    .height(panelHeight)
                    .background(AppColors.SurfaceHi, Radius.Lg)
                    .border(1.dp, Edge.HairlineStrong, Radius.Lg)
                    .padding(horizontal = 24.dp, vertical = 22.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "切换直播源",
                        color = TvText.Title,
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "${sources.size} 个可用",
                        color = TvText.Muted,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                Spacer(Modifier.height(16.dp))
                if (sources.isEmpty()) {
                    Text(
                        "暂无可用直播源",
                        color = TvText.Muted,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(start = 8.dp, top = 10.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentPadding = PaddingValues(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(sources) { idx, s ->
                            LiveSourceRow(
                                source = s,
                                selected = s.url == currentUrl,
                                requester = if (idx == 0) firstFocus else null,
                                onClick = { onPick(s) }
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 直播源行：与「切换来源 / 线路」弹窗的左列来源行（NfSourceRow）同规格 */
@Composable
private fun LiveSourceRow(
    source: LiveSourcePrefs.LiveSource,
    selected: Boolean,
    requester: FocusRequester?,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        Modifier
            .fillMaxWidth()
            .clip(Radius.Md)
            .background(
                when {
                    // 焦点落在品牌底上，浅色主题下 50% 透明会把品牌色冲淡、白字读不出，落实底
                    focused -> if (AppColors.lightOn()) AppColors.Brand else AppColors.Brand.copy(alpha = 0.5f)
                    selected -> if (AppColors.lightOn()) Color.Black.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.12f)
                    else -> AppColors.Surface.copy(alpha = 0.6f)
                }
            )
            .tvFocusRing(focused)
            .then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier
                    .size(9.dp)
                    .background(if (selected) AppColors.Brand else TvText.Muted, RoundedCornerShape(50))
            )
            Text(
                source.name,
                color = if (focused) Color.White else if (selected) TvText.Title else TvText.Section,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            when {
                selected -> Text("使用中", color = AppColors.Brand, style = MaterialTheme.typography.labelMedium)
                source.fromTvBox -> Text("TVBox", color = TvText.Muted, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun ChannelRow(
    channel: com.fongmi.android.tv.bean.Channel,
    playing: Boolean,
    requester: FocusRequester?,
    leftRequester: FocusRequester,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    // 焦点态优先于播放选中态：正在播的行同时被遥控器指着时，
    // 必须让焦点环胜出，否则用户分不清「焦点在哪」
    val bg = when { focused -> AppColors.SurfaceRaise
                    playing -> AppColors.Brand.copy(alpha = 0.14f)
                    else -> Color.Transparent }
    // 焦点环由 tvFocusRing 统一绘制（白线 + 内侧 keyline），此处只在播放态描品牌色边
    val border = when { focused -> Color.Transparent
                        playing -> AppColors.Brand.copy(alpha = 0.45f)
                        else -> Color.Transparent }
    val nameColor = when { focused -> TvText.Title
                           playing -> AppColors.Brand
                           else -> TvText.Title }
    Box(
        Modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(Radius.Md)
            .background(bg)
            .border(1.5.dp, border, Radius.Md)
            .tvFocusRing(focused, 12.dp)
            .then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
            .clickable(indication = null, interactionSource = interaction) { onClick() }
            .focusProperties { left = leftRequester }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                channel.number.ifBlank { "—" },
                color = if (playing && !focused) AppColors.Brand else TvText.Muted,
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                // 14sp 等宽数字比原 11sp 宽约三成：26dp 装不下三位以上号码，放宽到 30dp
                modifier = Modifier.width(30.dp)
            )
            Text(
                channel.name,
                color = nameColor,
                fontSize = 14.sp,
                fontWeight = if (playing || focused) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.weight(1f)
            )
            if (playing) PlayingBar()
        }
    }
}

/**
 * 直播功能面板按钮 —— 与点播播放器的 TvChip（TvPlayerActivity）同一套规格：
 * 圆角 Radius.Md、焦点态白底黑字、常态白 12% 底、tvFocusRing 白框、
 * bodyLarge 字号、内边距 18dp × 9dp、不放大。只留文案不带图标，
 * 保证全屏直播控制栏与点播功能栏视觉完全一致。
 */
@Composable
private fun LiveTvChip(
    label: String,
    onClick: () -> Unit,
    requester: FocusRequester? = null
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .clip(Radius.Md)
            .background(if (focused) Color.White else Color.White.copy(alpha = 0.12f))
            .tvFocusRing(focused)
            .then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .onPreviewKeyEvent { ev ->
                // 只认首帧按下：长按产生的重复事件不重复换台 / 重复开合
                val native = ev.nativeKeyEvent
                val isCenter = native.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                    native.keyCode == android.view.KeyEvent.KEYCODE_ENTER
                if (ev.type == KeyEventType.KeyDown && isCenter && native.repeatCount == 0) {
                    onClick(); true
                } else false
            }
            .padding(horizontal = 18.dp, vertical = 9.dp)
    ) {
        Text(
            label,
            color = if (focused) Color.Black else Color.White.copy(alpha = 0.88f),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PlayingBar() {
    // GPU 化：三个 infinite 动画的值只在 graphicsLayer（draw 阶段）lambda 里读取，
    // 每帧仅更新 RenderNode 的 scale/alpha 属性走 GPU 合成 —— 不重组、不重布局。
    // 各柱固定为最大高度，scaleY 把 (min..max) 动画区间映射回去，transformOrigin 底部对齐，
    // 视觉参数与旧实现一致（柱高 4-12 / 10-16 / 6-13dp，alpha 0.35-0.85）。
    val a1 by animateFloatAsState(
        targetValue = 0.5f,
        animationSpec = infiniteRepeatable(tween(300, easing = androidx.compose.animation.core.LinearEasing), RepeatMode.Reverse),
        label = "eq1"
    )
    val a2 by animateFloatAsState(
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(420, easing = androidx.compose.animation.core.LinearEasing), RepeatMode.Reverse),
        label = "eq2"
    )
    val a3 by animateFloatAsState(
        targetValue = 0.65f,
        animationSpec = infiniteRepeatable(tween(520, easing = androidx.compose.animation.core.LinearEasing), RepeatMode.Reverse),
        label = "eq3"
    )
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Box(
            Modifier
                .width(2.5.dp)
                .height(12.dp)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0.5f, 1f)
                    scaleY = (4f + a1 * 8f) / 12f
                    alpha = 0.35f + a1 * 0.5f
                }
                .clip(RoundedCornerShape(2.dp))
                .background(AppColors.Brand)
        )
        Box(
            Modifier
                .width(2.5.dp)
                .height(16.dp)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0.5f, 1f)
                    scaleY = (10f + a2 * 6f) / 16f
                    alpha = 0.35f + a2 * 0.5f
                }
                .clip(RoundedCornerShape(2.dp))
                .background(AppColors.Brand)
        )
        Box(
            Modifier
                .width(2.5.dp)
                .height(13.dp)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0.5f, 1f)
                    scaleY = (6f + a3 * 7f) / 13f
                    alpha = 0.35f + a3 * 0.5f
                }
                .clip(RoundedCornerShape(2.dp))
                .background(AppColors.Brand)
        )
    }
}

@Composable
private fun EmptyState(
    icon: String,
    title: String,
    desc: String,
    actionText: String,
    belowFocus: FocusRequester?,
    onAction: () -> Unit
) {
    val req = belowFocus ?: remember { FocusRequester() }
    Column(
        Modifier.fillMaxSize().padding(48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        // 图标装进圆角方块：emoji 直接漂在底上会显得散，收进容器后与按钮同一套语言
        Box(
            Modifier
                .size(96.dp)
                .clip(Radius.Lg)
                .background(AppColors.Surface.copy(alpha = 0.45f))
                .border(1.dp, AppColors.Hairline, Radius.Lg),
            contentAlignment = Alignment.Center
        ) {
            Text(icon, fontSize = 40.sp)
        }
        Spacer(Modifier.height(20.dp))
        Text(title, color = TvText.Title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(desc, color = TvText.Meta, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(28.dp))
        val interaction = remember { MutableInteractionSource() }
        val focused by interaction.collectIsFocusedAsState()
        Box(
            Modifier
                .clip(Radius.Md)
                .background(if (focused) AppColors.Brand else AppColors.SurfaceHi)
                .border(1.dp, if (focused) Color.Transparent else AppColors.Hairline, Radius.Md)
                .tvFocusRing(focused, 12.dp)
                .focusRequester(req)
                .clickable(indication = null, interactionSource = interaction) { onAction() }
                .padding(horizontal = 28.dp, vertical = 13.dp)
        ) {
            Text(
                actionText,
                color = if (focused) AppColors.OnBrand else TvText.Title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
