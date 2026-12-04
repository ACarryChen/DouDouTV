package com.chen.doudoutv.ui.tv.nf

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateRectAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.chen.doudoutv.core.LiveSourcePrefs
import com.chen.doudoutv.data.live.LiveRepository
import com.chen.doudoutv.player.LivePlayerSession
import com.chen.doudoutv.ui.theme.AppColors
import com.chen.doudoutv.ui.theme.Radius
import com.chen.doudoutv.ui.theme.TvText
import com.fongmi.android.tv.bean.Group
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * TV 端直播首页（live-tv-preview 规范）。
 *
 * 进入页面默认以页内小窗起播（16:9，内容区左上），右侧 440dp 常驻频道栏；
 * 播放器右下角提供明确的「全屏」焦点按钮，按 OK 后容器平滑放大至全屏，
 * 同一 [LivePlayerSession] 实例承接两种形态，不重新拉流。
 *
 * 遥控器交互：
 *   - 小窗：焦点默认落在频道列表（belowFocusRequester）；全屏按钮是独立焦点点；
 *   - 全屏：顶栏隐藏；OK / ↓ 呼出频道浮层；BACK 先收浮层、再回小窗。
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

    var live by remember { mutableStateOf<com.fongmi.android.tv.bean.Live?>(null) }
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

    // ---------- 直播源解析 ----------
    LaunchedEffect(reloadTick) {
        // 已配置清单分两类：
        // 显式 = 来源页录入(LIVE) + 自定义源（用户亲手配的，默认源只从这里选）
        // 自动 = TVBox 配置 live 字段自动提取（失效地址常见，只作最后兜底，不抢默认）
        val customs = LiveSourcePrefs.customSources(context)
        val pageLives = runCatching {
            withContext(Dispatchers.IO) { vm.liveSourceUrls() }
        }.getOrNull().orEmpty()
        val tvAuto = runCatching {
            withContext(Dispatchers.IO) { vm.tvBoxLiveUrls() }
        }.getOrNull().orEmpty()
        val explicit = pageLives + customs.map { it.name to it.url }
        val explicitUrls = explicit.map { it.second }.toHashSet()

        // 上次选中仅当落在显式清单内才尊重；TVBox 自动提取的残留（如失效的 pbs 地址）
        // 不当默认源 —— 这就是「自动选中未知来源一直转圈」的病灶
        val remembered = LiveSourcePrefs.current(context)
        val chosen = if (remembered.url.isNotBlank() && remembered.url in explicitUrls) {
            remembered.name to remembered.url
        } else {
            explicit.firstOrNull() ?: tvAuto.firstOrNull()?.let { "TVBox 直播" to it }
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
        val parsed = withTimeoutOrNull(15_000) {
            runCatching { LiveRepository.parse(chosen.second) }.getOrNull()
        }
        if (parsed != null) {
            live = parsed; loading = false
        } else {
            // 降级：解析失败 / 超时 → 报错并自动弹出源选择列表，用户手动切到可用源
            live = null; loading = false
            error = "「${chosen.first}」加载失败"
            showPicker = true
        }
    }

    val groups = remember(live) { live?.groups?.filter { it.channel.isNotEmpty() } ?: emptyList() }

    // ---------- PlayerManager 生命周期：跟 LiveScreen Composable 绑定 ----------
    val session = remember { LivePlayerSession(activity.lifecycleScope) { msg -> playError = msg } }
    val exoPlayer: ExoPlayer = remember(session) {
        session.attach { b, p ->
            buffering = b; playing = p; if (b) playError = null
        }
    }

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

    // 顶栏显隐：全屏时隐藏
    val navVisible = !fullscreen

    // ---------- 切频道起播 ----------
    fun playAt(groupIdx: Int, chIdx: Int) {
        val channel = groups.getOrNull(groupIdx)?.channel?.getOrNull(chIdx) ?: return
        playingGroup = groupIdx; playingChannel = chIdx; browseGroup = groupIdx
        elapsedSec = 0; playError = null; buffering = true
        session.play(channel)
    }

    // ---------- 全屏状态机 ----------
    fun enterFullscreen() { fullscreen = true; drawerOpen = false; overlayVisible = true; toolbarOpen = false }
    fun exitFullscreen() { fullscreen = false; drawerOpen = false; toolbarOpen = false }
    fun toggleDrawer() { drawerOpen = !drawerOpen }

    // Activity 级沉浸式全屏：隐藏 status/nav bar + 切横屏
    LaunchedEffect(fullscreen) {
        if (fullscreen) com.chen.doudoutv.core.ImmersiveHelper.enterImmersive(activity, forceLandscape = true)
        else com.chen.doudoutv.core.ImmersiveHelper.exitImmersive(activity)
    }

    LaunchedEffect(drawerOpen) {
        if (drawerOpen) { delay(200); runCatching { drawerRequester.requestFocus() } }
    }

    // 进度层 10s 自动收起（点播同款节奏）；功能面板展开时不显示进度层
    LaunchedEffect(fullscreen, overlayVisible, toolbarOpen) {
        if (fullscreen && overlayVisible && !toolbarOpen) {
            delay(10_000)
            overlayVisible = false
        }
    }

    // ---------- Back 键分层（对齐点播：功能面板 → 进度层 → 频道浮层 → 退出全屏） ----------
    BackHandler(enabled = fullscreen) {
        when {
            toolbarOpen -> toolbarOpen = false
            overlayVisible -> overlayVisible = false
            drawerOpen -> drawerOpen = false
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
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    androidx.compose.material3.CircularProgressIndicator(color = AppColors.Brand)
                }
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
                    onEnterFullscreen = { enterFullscreen() },
                    fullscreen = fullscreen,
                    drawerOpen = drawerOpen,
                    overlayVisible = overlayVisible,
                    toolbarOpen = toolbarOpen,
                    onToggleOverlay = { overlayVisible = !overlayVisible },
                    onToggleToolbar = { toolbarOpen = !toolbarOpen },
                    onHideOverlay = { overlayVisible = false },
                    onShowOverlay = { overlayVisible = true },
                    onToggleDrawer = { toggleDrawer() },
                    onExitFullscreen = { exitFullscreen() },
                    sourceName = sourceName,
                    buffering = buffering,
                    playing = playing,
                    playError = playError,
                    elapsedSec = elapsedSec,
                    navFocused = navFocus,
                    exoPlayer = exoPlayer,
                    navHeightDp = shell?.navHeight ?: 56.dp,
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
            navInFlow = !fullscreen,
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
        // 第一步：先同步铺本地源（打开即有内容，不出现首帧空白）
        pickerSources = (LiveSourcePrefs.customSources(context) + LiveSourcePrefs.BUILTIN_SOURCES)
            .distinctBy { it.url }
        // 第二步：补齐来源页 LIVE 与 TVBox live（lives 数组带真实名字，全部取出）
        val list = mutableListOf<LiveSourcePrefs.LiveSource>()
        list += LiveSourcePrefs.customSources(context)
        val fromPage = runCatching {
            withContext(Dispatchers.IO) { vm.liveSourceUrls() }
        }.getOrNull().orEmpty()
        list += fromPage.map { (n, u) -> LiveSourcePrefs.LiveSource(n, u) }
        val tvEntries = runCatching {
            withContext(Dispatchers.IO) { vm.tvBoxLiveEntries() }
        }.getOrNull().orEmpty()
        list += tvEntries.map { (n, u) -> LiveSourcePrefs.LiveSource(n, u, fromTvBox = true) }
        // 内置测试源只在「一个配置源都没有」时才露脸，避免污染用户已配置的线路列表
        if (list.isEmpty()) list += LiveSourcePrefs.BUILTIN_SOURCES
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
    onToggleOverlay: () -> Unit,
    onToggleToolbar: () -> Unit,
    onHideOverlay: () -> Unit,
    onShowOverlay: () -> Unit,
    sourceName: String,
    buffering: Boolean,
    playing: Boolean,
    playError: String?,
    elapsedSec: Int,
    navFocused: Boolean,
    exoPlayer: ExoPlayer,
    navHeightDp: androidx.compose.ui.unit.Dp,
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
    // 播放区固定 70%、右侧节目列表栏固定 30%：不再受固定 440dp 挤压，
    // 小屏电视上左栏比例恒定，画面不会被右侧过宽挤到变形；contentW 异常为 0 时兜底非负
    val playerW = (contentW * 0.70f).coerceAtLeast(0.dp)
    val panelW = (contentW * 0.30f).coerceAtLeast(0.dp)
    val playerH = playerW * (9f / 16f)

    // 全屏动画矩形（必须用 pixel，animateRectAsState 驱动）
    val fullPxLeft = 0f
    val fullPxTop = 0f
    val fullPxRight = with(density) { screenW.toPx() }
    val fullPxBottom = with(density) { screenH.toPx() }

    val smallPxLeft = with(density) { paddingX.toPx() }
    val smallPxTop = with(density) { top.toPx() }
    val smallPxRight = with(density) { (paddingX + playerW).toPx() }
    val smallPxBottom = with(density) { (top + playerH).toPx() }

    val targetRect: Rect = if (fullscreen) Rect(fullPxLeft, fullPxTop, fullPxRight, fullPxBottom)
                            else Rect(smallPxLeft, smallPxTop, smallPxRight, smallPxBottom)
    val animRect by animateRectAsState(targetValue = targetRect, label = "player_rect")

    val elapsedText = "%02d:%02d:%02d".format(elapsedSec / 3600, (elapsedSec / 60) % 60, elapsedSec % 60)
    val currentCh = groups.getOrNull(playingGroup)?.channel?.getOrNull(playingChannel)

    Box(Modifier.fillMaxSize()) {

        // ========== 播放器共享容器 ==========
        val px = with(density) { animRect.left.toDp() }
        val py = with(density) { animRect.top.toDp() }
        val pw = with(density) { (animRect.right - animRect.left).toDp() }
        val ph = with(density) { (animRect.bottom - animRect.top).toDp() }

        Box(
            Modifier
                .padding(start = px, top = py)
                .width(pw)
                .height(ph)
                .clip(if (fullscreen) RoundedCornerShape(0) else Radius.Md)
                .background(Color.Black)
                .then(
                    if (!fullscreen) Modifier.border(1.dp, Color.White.copy(alpha = 0.08f), Radius.Md)
                    else Modifier
                )
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        this.player = exoPlayer
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        useController = false
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                        // 关闭 media3 自带 spinner：加载图标只由页面 overlay 唯一提供，避免双重转圈
                        setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    }
                },
                update = { pv -> if (pv.player !== exoPlayer) pv.player = exoPlayer }
            )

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
                            if (event.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (event.key) {
                                // MENU：呼出/收起功能面板（点播同款交互）
                                androidx.compose.ui.input.key.Key.Menu -> {
                                    onToggleToolbar(); true
                                }
                                // ↑/OK：唤出进度层
                                androidx.compose.ui.input.key.Key.DirectionUp,
                                androidx.compose.ui.input.key.Key.DirectionCenter,
                                androidx.compose.ui.input.key.Key.Enter -> {
                                    if (!overlayVisible && !toolbarOpen) {
                                        onShowOverlay(); true
                                    } else false
                                }
                                // ↓：直接开功能面板
                                androidx.compose.ui.input.key.Key.DirectionDown -> {
                                    if (!toolbarOpen) { onToggleToolbar(); true } else false
                                }
                                else -> false
                            }
                        }
                ) {
                    LaunchedEffect(keyRequester, toolbarOpen, drawerOpen) {
                        if (!toolbarOpen && !drawerOpen) runCatching { keyRequester.requestFocus() }
                    }
                }

                // 顶栏信息（点播 TvProgressBar 标题层样式）
                AnimatedVisibility(
                    visible = overlayVisible && !toolbarOpen,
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
                                    Text("${groups.getOrNull(playingGroup)?.name ?: ""} · $sourceName", color = Color.White, fontSize = 10.5.sp)
                                }
                            }
                        }
                    }
                }

                // ---------- 进度层（点播 TvProgressBar 样式：时长 pill + 直播条 + 提示行） ----------
                AnimatedVisibility(
                    visible = overlayVisible && !toolbarOpen,
                    enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
                    exit = fadeOut() + slideOutVertically(targetOffsetY = { it }),
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.72f)))
                            .padding(start = 44.dp, end = 44.dp, top = 24.dp, bottom = 34.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            // 直播条：品牌色实条延伸全宽（无进度概念，替代点播 SeekBar）
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("直播", color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp)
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
                                    Text(elapsedText, color = Color.White, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                }
                            }
                            // 提示行（点播 meta 行样式：10sp 半透明）
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (buffering && !playing) "缓冲中…"
                                    else if (playing) "直播中"
                                    else "已暂停",
                                    color = if (buffering && !playing) AppColors.Brand else Color.White.copy(alpha = 0.55f),
                                    fontSize = 10.sp
                                )
                                Spacer(Modifier.weight(1f))
                                Text("MENU 功能面板 · OK 频道列表", color = Color.White.copy(alpha = 0.4f), fontSize = 10.sp)
                            }
                        }
                    }
                }

                // ---------- 功能面板（点播 TvFunctionPanel 样式：底部渐变 + TvChip 按钮行） ----------
                AnimatedVisibility(
                    visible = toolbarOpen,
                    enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
                    exit = fadeOut() + slideOutVertically(targetOffsetY = { it }),
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    val toolbarRequester = remember { FocusRequester() }
                    LaunchedEffect(Unit) { delay(250); runCatching { toolbarRequester.requestFocus() } }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.85f)))
                            .padding(start = 44.dp, end = 44.dp, top = 28.dp, bottom = 34.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            LiveTvChip(
                                label = if (playing) "⏸ 暂停" else "▶ 播放",
                                onClick = onPlayToggle,
                                requester = toolbarRequester
                            )
                            LiveTvChip(
                                label = "⧐ 上一台",
                                onClick = { onSelect(playingGroup, (playingChannel - 1).coerceAtLeast(0)) }
                            )
                            LiveTvChip(
                                label = "下一台 ⧘",
                                onClick = {
                                    val max = (groups.getOrNull(playingGroup)?.channel?.size ?: 1) - 1
                                    onSelect(playingGroup, (playingChannel + 1).coerceAtMost(max))
                                }
                            )
                            LiveTvChip(label = "☰ 频道", onClick = { onToggleDrawer() })
                            LiveTvChip(label = "⛭ 直播源", onClick = { onOpenSourceDialog() })
                            LiveTvChip(label = "⤡ 退出全屏", onClick = { onExitFullscreen() })
                        }
                    }
                }
            }

            // 加载 / 失败 覆盖层
            AnimatedVisibility(
                visible = buffering && !playing,
                enter = fadeIn(), exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        androidx.compose.material3.CircularProgressIndicator(color = AppColors.Brand, modifier = Modifier.size(32.dp))
                        Text("正在接入直播源", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text("频道列表仍可操作", color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp)
                    }
                }
            }
            AnimatedVisibility(
                visible = playError != null,
                enter = fadeIn(), exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.58f)), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("⚠", color = AppColors.Danger, fontSize = 28.sp)
                        Text("该频道暂时无法播放", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(playError ?: "可切换其他频道或检查直播源", color = Color.White.copy(alpha = 0.6f), fontSize = 11.5.sp)
                    }
                }
            }
        }

        // ========== 小窗形态：右下全屏按钮 + 频道信息 + 常驻侧栏 ==========
        if (!fullscreen) {
            // 频道信息：播放器下方
            Box(
                Modifier
                    .padding(start = paddingX, top = top + playerH + 18.dp)
                    .width(playerW)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(currentCh?.name ?: "", color = TvText.Title, fontSize = 24.sp, fontWeight = FontWeight(700))
                    Text(
                        "${groups.getOrNull(playingGroup)?.name ?: ""} · 已直播 $elapsedText",
                        color = TvText.Meta, fontSize = 12.sp
                    )
                }
            }

            // 全屏按钮 + 播放按钮：播放器右下
            // coerceAtLeast 兜底：小屏 / 配置变化瞬间 playerW 可能算出负值，
            // Compose padding 不接受负数会直接抛 IllegalArgumentException 崩溃
            Row(
                Modifier
                    .padding(
                        start = (paddingX + playerW - 140.dp).coerceAtLeast(0.dp),
                        top = (top + playerH - 44.dp).coerceAtLeast(0.dp)
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    text = if (playing) "暂停" else "播放",
                    icon = if (playing) "⏸" else "▶",
                    onClick = onPlayToggle
                )
                FullscreenButton(
                    requester = fsRequester,
                    onClick = onEnterFullscreen
                )
            }

            // 右侧常驻频道栏（小窗形态）
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = paddingX, top = top)
                    .width(panelW)
                    .fillMaxSize()
            ) {
                ChannelPanel(
                    groups = groups,
                    browseGroup = browseGroup,
                    playingGroup = playingGroup,
                    playingChannel = playingChannel,
                    sourceName = sourceName,
                    onBrowseGroup = onBrowseGroup,
                    onSelect = onSelect,
                    drawerMode = false,
                    panelRequester = listRequester,
                    onOpenSourceDialog = onOpenSourceDialog,
                    onToggleDrawer = onToggleDrawer,
                    collapsible = false,
                    drawerOpen = false
                )
            }
        }

        // ========== 全屏浮层：右侧频道抽屉 ==========
        AnimatedVisibility(
            visible = fullscreen && drawerOpen,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 28.dp, top = 82.dp, bottom = 26.dp)
                .width(372.dp)
        ) {
            ChannelPanel(
                groups = groups,
                browseGroup = browseGroup,
                playingGroup = playingGroup,
                playingChannel = playingChannel,
                sourceName = sourceName,
                onBrowseGroup = onBrowseGroup,
                onSelect = onSelect,
                drawerMode = true,
                panelRequester = drawerRequester,
                onOpenSourceDialog = onOpenSourceDialog,
                onToggleDrawer = onToggleDrawer,
                collapsible = true,
                drawerOpen = true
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
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        Modifier
            .clip(Radius.Md)
            .background(
                if (focused) AppColors.Brand
                else Color.White.copy(alpha = 0.12f)
            )
            .border(1.5.dp, if (focused) AppColors.FocusRing else Color.White.copy(alpha = 0.24f), Radius.Md)
            .focusable(interactionSource = interaction)
            .focusRequester(requester)
            .clickable(indication = null, interactionSource = interaction) { onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("全屏", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight(600))
            Text("⤢", color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp)
        }
    }
}

@Composable
private fun IconButton(text: String, icon: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        Modifier
            .clip(Radius.Md)
            .background(if (focused) AppColors.SurfaceRaise else Color.White.copy(alpha = 0.12f))
            .border(1.5.dp, if (focused) AppColors.FocusRing else Color.White.copy(alpha = 0.18f), Radius.Md)
            .focusable(interactionSource = interaction)
            .clickable(indication = null, interactionSource = interaction) { onClick() }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(icon, color = Color.White, fontSize = 14.sp)
    }
}

/**
 * 共用频道面板。
 * drawerMode=true  → 全屏浮层：SurfaceHi + 圆角 + 毛玻璃背景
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
    drawerOpen: Boolean
) {
    // 面板本体只做纯内容 + 背景/圆角；位置和尺寸由调用方控制。
    // 背景一律半透明主题色：压在页面主题底色上，与分类页观感统一，不再是实心浅色块
    Box(
        Modifier.fillMaxSize()
            .then(
                if (drawerMode) Modifier
                    .clip(Radius.Lg)
                    .background(AppColors.SurfaceHi.copy(alpha = 0.88f))
                    .border(1.dp, AppColors.Hairline.copy(alpha = 0.14f), Radius.Lg)
                else Modifier.background(AppColors.Surface.copy(alpha = 0.78f))
            )
    ) {
        Column(
            Modifier.fillMaxSize().padding(top = 18.dp)
        ) {
            // 第一行：直播源选择框 —— 框内直播源名 + 后标分类数量，点击打开源选择器；
            // 原独立「源：xxx」入口已并入此框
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
                        .border(1.dp, if (srcFocused) AppColors.FocusRing else AppColors.Hairline, Radius.Md)
                        .focusable(interactionSource = srcInteraction)
                        .clickable(indication = null, interactionSource = srcInteraction) { onOpenSourceDialog() }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(5.dp).clip(RoundedCornerShape(50)).background(AppColors.Ok))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        sourceName.ifBlank { "未配置直播源" },
                        color = TvText.Title, fontSize = 13.sp, fontWeight = FontWeight(600),
                        maxLines = 1, softWrap = false
                    )
                    Spacer(Modifier.weight(1f))
                    Text("${groups.size} 分类", color = TvText.Muted, fontSize = 11.sp)
                }
                if (collapsible) {
                    Spacer(Modifier.width(6.dp))
                    val closeInteraction = remember { MutableInteractionSource() }
                    val closeFocused by closeInteraction.collectIsFocusedAsState()
                    Box(
                        Modifier
                            .clip(Radius.Md)
                            .background(if (closeFocused) AppColors.SurfaceRaise else Color.Transparent)
                            .border(1.dp, if (closeFocused) AppColors.FocusRing else AppColors.Hairline, Radius.Md)
                            .focusable(interactionSource = closeInteraction)
                            .clickable(indication = null, interactionSource = closeInteraction) { onToggleDrawer() }
                            .size(28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("✕", color = TvText.Meta, fontSize = 12.sp, fontWeight = FontWeight(700))
                    }
                }
            }

            val tabState = rememberLazyListState()
            LazyRow(
                state = tabState,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 24.dp),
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
                                       focused -> AppColors.FocusRing
                                       else -> Color.Transparent },
                                Radius.Md
                            )
                            .focusable(interactionSource = interaction)
                            .clickable(indication = null, interactionSource = interaction) { onBrowseGroup(idx) }
                            .padding(horizontal = 11.dp, vertical = 5.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                g.name,
                                color = when { selected -> AppColors.Brand
                                            focused -> TvText.Title
                                            else -> TvText.Meta },
                                fontSize = 12.sp, fontWeight = FontWeight(600)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(g.channel.size.toString(), color = TvText.Muted, fontSize = 10.sp)
                        }
                    }
                }
            }

            // 频道行
            val safeBrowse = browseGroup.coerceIn(0, (groups.size - 1).coerceAtLeast(0))
            val currentGroup = groups.getOrNull(safeBrowse)
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 8.dp, bottom = 24.dp, start = 12.dp, end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (currentGroup != null) {
                    itemsIndexed(currentGroup.channel) { idx, ch ->
                        val playing = safeBrowse == playingGroup && idx == playingChannel
                        val isFirstInList = idx == 0
                        val requester = if (isFirstInList) panelRequester else null
                        ChannelRow(
                            channel = ch,
                            playing = playing,
                            requester = requester,
                            onClick = { onSelect(safeBrowse, idx) }
                        )
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("↑↓ 选择 · OK 换台", color = TvText.Muted, fontSize = 10.sp)
                Spacer(Modifier.weight(1f))
                Text("BACK 返回", color = TvText.Muted, fontSize = 10.sp)
            }
        }
    }
}

/**
 * 直播源切换选择器：直接列出全部可用直播源（自定义 / 来源页 LIVE / TVBox / 内置），
 * 点选即切换生效。替代原配置管理弹窗 —— 切源不再进二级配置窗口。
 */
@Composable
private fun LiveSourcePicker(
    sources: List<LiveSourcePrefs.LiveSource>,
    currentUrl: String,
    onPick: (LiveSourcePrefs.LiveSource) -> Unit,
    onDismiss: () -> Unit
) {
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(160); runCatching { firstFocus.requestFocus() } }
    BackHandler(onBack = onDismiss)
    Box(
        Modifier
            .fillMaxSize()
            // 置于最上层：确保遮罩与卡片压过顶栏（与 NfScaffold 同父时 zIndex 决定层级）
            .zIndex(999f)
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() }
            ) { onDismiss() },
        contentAlignment = Alignment.Center
    ) {
        // 卡片本体：拦截点击穿透到遮罩。单列内容较窄，宽度收到 360dp，仅保留垂直滚动
        Box(
            Modifier
                .width(360.dp)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                .background(AppColors.SurfaceHi)
                .border(1.dp, AppColors.Hairline.copy(alpha = 0.14f), androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() }
                ) { }
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("切换直播源", color = TvText.Title, fontSize = 17.sp, fontWeight = FontWeight(700))
                    Spacer(Modifier.width(10.dp))
                    Text("${sources.size} 个可用", color = TvText.Muted, fontSize = 11.5.sp)
                }
                if (sources.isEmpty()) {
                    Text(
                        "暂无可用直播源",
                        color = TvText.Muted, fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 26.dp)
                    )
                } else {
                    LazyColumn(Modifier.heightIn(max = 380.dp).padding(bottom = 6.dp)) {
                        itemsIndexed(sources) { idx, s ->
                            SourcePickRow(
                                source = s,
                                selected = s.url == currentUrl,
                                requester = if (idx == 0) firstFocus else null,
                                onClick = { onPick(s) }
                            )
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 12.dp)) {
                    Text("↑↓ 选择 · OK 切换 · BACK 返回", color = TvText.Meta, fontSize = 11.sp)
                }
            }
        }
    }
}

/** 选择器行：样式与频道行同构（焦点环 / 选中 Brand 高亮 / 使用中徽章） */
@Composable
private fun SourcePickRow(
    source: LiveSourcePrefs.LiveSource,
    selected: Boolean,
    requester: FocusRequester?,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val bg = when {
        selected -> AppColors.Brand.copy(alpha = 0.14f)
        focused -> AppColors.SurfaceRaise
        else -> Color.Transparent
    }
    val border = when {
        selected -> AppColors.Brand.copy(alpha = 0.45f)
        focused -> AppColors.FocusRing
        else -> Color.Transparent
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 3.dp)
            .clip(Radius.Md)
            .background(bg)
            .border(1.dp, border, Radius.Md)
            .focusable(interactionSource = interaction)
            .then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
            .clickable(indication = null, interactionSource = interaction) { onClick() }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                source.name,
                color = if (selected) AppColors.Brand else TvText.Title,
                fontSize = 13.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1
            )
            Text(
                source.url,
                color = TvText.Meta, fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        Spacer(Modifier.width(10.dp))
        when {
            selected -> Text("使用中", color = AppColors.Brand, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
            source.fromTvBox -> Text("TVBox", color = TvText.Muted, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun ChannelRow(
    channel: com.fongmi.android.tv.bean.Channel,
    playing: Boolean,
    requester: FocusRequester?,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val bg = when { playing -> AppColors.Brand.copy(alpha = 0.14f)
                    focused -> AppColors.SurfaceRaise
                    else -> Color.Transparent }
    val border = when { playing -> AppColors.Brand.copy(alpha = 0.45f)
                        focused -> AppColors.FocusRing
                        else -> Color.Transparent }
    Box(
        Modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(Radius.Md)
            .background(bg)
            .border(1.5.dp, border, Radius.Md)
            .focusable(interactionSource = interaction)
            .then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
            .clickable(indication = null, interactionSource = interaction) { onClick() }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                channel.number.ifBlank { "—" },
                color = if (playing) AppColors.Brand else TvText.Muted,
                fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.width(26.dp)
            )
            Text(
                channel.name,
                color = if (playing) AppColors.Brand else TvText.Title,
                fontSize = 13.5.sp,
                fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.weight(1f)
            )
            if (playing) PlayingBar()
        }
    }
}

/**
 * 直播功能面板按钮 —— 完全复制点播 TvPlayerActivity.TvChip 的规格：
 * 高 30dp / 圆角 15dp / 11sp SemiBold / 焦点态 Brand 底 + OnBrand 字 + FocusRing 描边 + scale 1.06。
 * 保证直播与点播功能栏视觉一致。
 */
@Composable
private fun LiveTvChip(
    label: String,
    onClick: () -> Unit,
    requester: FocusRequester? = null
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        Modifier
            .height(30.dp)
            .scale(if (focused) 1.06f else 1f)
            .clip(RoundedCornerShape(15.dp))
            .background(if (focused) AppColors.Brand else AppColors.SurfaceHi)
            .border(
                if (focused) 2.dp else 1.dp,
                if (focused) AppColors.FocusRing else AppColors.Hairline,
                RoundedCornerShape(15.dp)
            )
            .focusable(interactionSource = interaction)
            .then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
            .clickable(indication = null, interactionSource = interaction) { onClick() }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            color = if (focused) AppColors.OnBrand else AppColors.TextPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun PlayingBar() {
    // 简化：用 3 根静态 Pill + 动画 alpha 代替 infiniteRepeatable（避免 Compose key 签名变化）
    val anim1 by animateFloatAsState(
        targetValue = 0.5f,
        animationSpec = infiniteRepeatable(tween(300, easing = androidx.compose.animation.core.LinearEasing), RepeatMode.Reverse),
        label = "eq1"
    )
    val anim2 by animateFloatAsState(
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(420, easing = androidx.compose.animation.core.LinearEasing), RepeatMode.Reverse),
        label = "eq2"
    )
    val anim3 by animateFloatAsState(
        targetValue = 0.65f,
        animationSpec = infiniteRepeatable(tween(520, easing = androidx.compose.animation.core.LinearEasing), RepeatMode.Reverse),
        label = "eq3"
    )
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Box(Modifier.width(2.5.dp).height((4 + anim1 * 8).dp).clip(RoundedCornerShape(2.dp)).background(AppColors.Brand.copy(alpha = 0.35f + anim1 * 0.5f)))
        Box(Modifier.width(2.5.dp).height((10 + anim2 * 6).dp).clip(RoundedCornerShape(2.dp)).background(AppColors.Brand.copy(alpha = 0.35f + anim2 * 0.5f)))
        Box(Modifier.width(2.5.dp).height((6 + anim3 * 7).dp).clip(RoundedCornerShape(2.dp)).background(AppColors.Brand.copy(alpha = 0.35f + anim3 * 0.5f)))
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
        Text(icon, fontSize = 64.sp)
        Spacer(Modifier.height(16.dp))
        Text(title, color = TvText.Title, fontSize = 22.sp, fontWeight = FontWeight(700))
        Spacer(Modifier.height(8.dp))
        Text(desc, color = TvText.Meta, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(28.dp))
        val interaction = remember { MutableInteractionSource() }
        val focused by interaction.collectIsFocusedAsState()
        Box(
            Modifier
                .clip(Radius.Md)
                .background(if (focused) AppColors.Brand else AppColors.SurfaceHi)
                .border(1.dp, if (focused) AppColors.FocusRing else AppColors.Hairline, Radius.Md)
                .focusable(interactionSource = interaction)
                .focusRequester(req)
                .clickable(indication = null, interactionSource = interaction) { onAction() }
                .padding(horizontal = 28.dp, vertical = 13.dp)
        ) {
            Text(actionText, color = if (focused) AppColors.OnBrand else TvText.Title, fontSize = 15.sp, fontWeight = FontWeight(600))
        }
    }
}
