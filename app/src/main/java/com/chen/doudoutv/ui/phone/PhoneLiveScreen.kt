package com.chen.doudoutv.ui.phone

import android.content.pm.ActivityInfo
import android.os.Build
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import com.chen.doudoutv.ui.components.phoneGlass
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.chen.doudoutv.R
import com.chen.doudoutv.core.LiveSourcePrefs
import com.chen.doudoutv.data.live.LiveRepository
import com.chen.doudoutv.player.LivePlayerSession
import com.chen.doudoutv.ui.LibraryViewModel
import com.chen.doudoutv.ui.player.PlayerPillBackground
import com.chen.doudoutv.ui.theme.AppColors
import com.chen.doudoutv.ui.theme.Radius
import com.chen.doudoutv.ui.theme.themeBackdrop
import com.fongmi.android.tv.bean.Group
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 手机端直播首页（live-redesign-preview 规范）。
 *
 * 内嵌播放器常驻顶部（16:9），下方是「分组 tab + 频道列表」；
 * 切换频道直接在当前播放器实例上起播，不跳 Activity、不重建 PlayerManager。
 *
 * 全屏：用独立 Dialog 窗口承载（对齐点播 PhonePlayerActivity 的沉浸式标准）——
 * PhoneApp 的玻璃底栏是应用级浮层，页面内内容永远盖不住它，只有独立窗口才能
 * 真正铺满整屏；Dialog 窗口内隐藏 status/nav bar + 强制横屏 + cutout 延伸。
 * 播放器实例在两个 PlayerView 之间共享，进出全屏不重新拉流。
 */
@UnstableApi
@Composable
fun PhoneLiveScreen(
    vm: LibraryViewModel,
    onPlay: (String, String, String, String) -> Unit,
    onGoSources: () -> Unit = {}
) {
    val context = LocalContext.current
    val activity = context as ComponentActivity

    // 【重要】FongMi 的 Live.equals() 只比较 name（Live.java:379-384），而 LiveRepository.parse
    // 建的是 Live("Custom", url)，name 恒为 "Custom"：
    //   · mutableStateOf 默认用结构相等策略 → 换源时 live = parsed 被判定「没变」而丢弃写入，
    //     界面继续显示上一个源的频道（症状：切换源后还播旧的，必须重进页面才对）；
    //   · remember(live) 的 key 同样走 equals → 缓存永不失效。
    // 改用引用相等 + liveEpoch 做 remember key，保证换源穿透到 UI。
    var live by remember { mutableStateOf<com.fongmi.android.tv.bean.Live?>(null, referentialEqualityPolicy()) }
    /** 每次解析出新 Live 自增：作为 remember 的 key，绕开 Live.equals 只比 name 的坑 */
    var liveEpoch by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var sourceName by remember { mutableStateOf("") }
    var sourceUrl by remember { mutableStateOf("") }
    var reloadTick by remember { mutableIntStateOf(0) }
    var showSourceDialog by remember { mutableStateOf(false) }
    /** 来源页录入的 LIVE 来源（源管理弹窗展示用），随选源链一起刷新 */
    var pageSources by remember { mutableStateOf<List<LiveSourcePrefs.LiveSource>>(emptyList()) }
    /** 平铺直播源选择列表（不分组）：来源页 + 自定义 + TVBox，内置测试源仅在全空时露出 */
    var phonePickerSources by remember { mutableStateOf<List<LiveSourcePrefs.LiveSource>>(emptyList()) }

    var playingGroup by remember { mutableIntStateOf(0) }
    var playingChannel by remember { mutableIntStateOf(0) }
    var browseGroup by remember { mutableIntStateOf(0) }
    var buffering by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var playError by remember { mutableStateOf<String?>(null) }
    var elapsedSec by remember { mutableIntStateOf(0) }
    var fullscreen by remember { mutableStateOf(false) }
    /** 全屏朝向：false = 横屏全屏，true = 竖屏全屏（内嵌页两个图标按钮分别进入） */
    var fullscreenPortrait by remember { mutableStateOf(false) }

    // ---------- 播放器会话（跨全屏/内嵌共享同一实例）----------
    // 声明提到加载逻辑之前：换源成功后要在 LaunchedEffect 里直接 session.play 起播首频道
    val session = remember { LivePlayerSession(activity.lifecycleScope) { msg -> playError = msg } }
    val exoPlayer: ExoPlayer = remember(session) {
        session.attach { b, p -> buffering = b; playing = p; if (b) playError = null }
    }

    LaunchedEffect(reloadTick) {
        // 只认用户亲手配的源：来源页 LIVE 来源 + 自定义源。
        // TVBox 自动发现的直播源一律不用（质量不可控，之前还会卡住整个初始化链路）。
        val customs = LiveSourcePrefs.customSources(context)
        val pageLives = runCatching {
            withContext(Dispatchers.IO) { vm.liveSourceUrls() }
        }.getOrNull().orEmpty()
        val explicit = pageLives + customs.map { it.name to it.url }
        pageSources = pageLives.map { (n, u) -> LiveSourcePrefs.LiveSource(n, u) }
        // 组装平铺选择列表（无分组）：只列用户亲手配的源
        val pickerList = mutableListOf<LiveSourcePrefs.LiveSource>()
        pickerList += pageSources
        pickerList += customs
        phonePickerSources = pickerList.distinctBy { it.url }

        val remembered = LiveSourcePrefs.current(context)
        val chosen = if (remembered.url.isNotBlank()) {
            remembered.name to remembered.url
        } else {
            explicit.firstOrNull()
        }

        if (chosen == null) {
            live = null; loading = false; error = null
            sourceName = ""; sourceUrl = ""
            return@LaunchedEffect
        }
        sourceName = chosen.first; sourceUrl = chosen.second
        loading = true; error = null
        // 带超时解析：失效地址 OkHttp 要 30s 才超时，15s 没起来直接降级
        val parsed = withTimeoutOrNull(8_000) {
            runCatching { LiveRepository.parse(chosen.second) }.getOrNull()
        }
        if (parsed != null) {
            live = parsed; loading = false
            liveEpoch++
            // 换源即生效：频道结构整个换了，旧的 playingGroup/playingChannel 索引可能越界
            // （currentCh 取到 null、频道栏高亮错位），而且不主动起播的话画面还停在旧流上 ——
            // 用户看到的就是「转了个圈什么都没变，重进页面才换过来」。这里直接归零并起播首频道。
            val newGroups = parsed.groups.filter { it.channel.isNotEmpty() }
            playingGroup = 0; playingChannel = 0; browseGroup = 0
            elapsedSec = 0; playError = null
            if (reloadTick > 0 && newGroups.isNotEmpty()) {
                // reloadTick=0 是首次进入：保持原有交互（进页面不自动拉流，等用户点频道）
                val first = newGroups[0].channel[0]
                buffering = true
                session.play(first)
            }
        } else {
            // 降级：解析失败 / 超时 → 报错并自动弹源列表，用户手动切到可用源
            live = null; loading = false
            error = "「${chosen.first}」加载失败"
            showSourceDialog = true
        }
    }

    // key 用 liveEpoch，不用 live 本身 —— Live.equals 只比 name（恒为 "Custom"），
    // 用 live 当 key 会让缓存永不失效，换源后频道列表还停留在旧源的数据上。
    val groups = remember(liveEpoch) { live?.groups?.filter { it.channel.isNotEmpty() } ?: emptyList() }

    DisposableEffect(playing) {
        if (!playing) { elapsedSec = 0; onDispose {} } else {
            val job = activity.lifecycleScope.launch {
                while (true) { delay(1000); if (session.player?.isPlaying == true) elapsedSec++ }
            }
            onDispose { job.cancel() }
        }
    }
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

    fun playAt(g: Int, c: Int) {
        val ch = groups.getOrNull(g)?.channel?.getOrNull(c) ?: return
        playingGroup = g; playingChannel = c; browseGroup = g
        elapsedSec = 0; playError = null; buffering = true
        session.play(ch)
    }

    // 主题光晕背景（与手机首页同源），不用平色底，保持全局主题风格一致
    Box(Modifier.fillMaxSize().themeBackdrop()) {
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = AppColors.Brand)
            }
            error != null -> PhoneError(error ?: "加载失败", onRetry = { reloadTick++ })
            live == null || groups.isEmpty() -> PhoneEmpty(onGoSources = { vm.requestAutoAddSource(); onGoSources() })
            else -> PhoneLiveContent(
                groups = groups,
                playingGroup = playingGroup,
                playingChannel = playingChannel,
                browseGroup = browseGroup,
                onBrowseGroup = { browseGroup = it },
                onSelect = { g, c -> playAt(g, c) },
                onEnterFullscreen = { fullscreenPortrait = false; fullscreen = true },
                onEnterPortraitFullscreen = { fullscreenPortrait = true; fullscreen = true },
                fullscreen = fullscreen,
                sourceName = sourceName,
                elapsedSec = elapsedSec,
                buffering = buffering,
                playing = playing,
                playError = playError,
                exoPlayer = exoPlayer,
                onSourceClick = { showSourceDialog = true },
                onPlayPause = {
                    if (session.player?.isPlaying == true) session.setPlaying(false) else session.setPlaying(true)
                }
            )
        }

        if (showSourceDialog) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() }
                    ) { showSourceDialog = false },
                contentAlignment = Alignment.Center
            ) {
                // 平铺直播源选择器：不分组、启用项尾标、固定高度滚动
                PhoneLiveSourcePicker(
                    sources = phonePickerSources,
                    currentUrl = sourceUrl,
                    onPick = { s ->
                        LiveSourcePrefs.saveCurrent(context, s.name, s.url)
                        showSourceDialog = false
                        reloadTick++
                    },
                    onDismiss = { showSourceDialog = false }
                )
            }
        }
    }

    // ---------- 全屏：独立 Dialog 窗口（对齐点播沉浸式标准） ----------
    if (fullscreen && groups.isNotEmpty()) {
        PhoneLiveFullscreenDialog(
            activity = activity,
            exoPlayer = exoPlayer,
            groups = groups,
            playingGroup = playingGroup,
            playingChannel = playingChannel,
            browseGroup = browseGroup,
            onBrowseGroup = { browseGroup = it },
            onSelect = { g, c -> playAt(g, c) },
            sourceName = sourceName,
            elapsedSec = elapsedSec,
            buffering = buffering,
            playing = playing,
            playError = playError,
            onPlayPause = {
                if (session.player?.isPlaying == true) session.setPlaying(false) else session.setPlaying(true)
            },
            onExit = { fullscreen = false },
            // 竖屏全屏：保持设备当前朝向；横屏全屏：强制横屏
            portrait = fullscreenPortrait
        )
    }
}

// ============================================================================
// 全屏 Dialog：独立窗口 + 沉浸式 + 横屏
// ============================================================================

@UnstableApi
@Composable
private fun PhoneLiveFullscreenDialog(
    activity: ComponentActivity,
    exoPlayer: ExoPlayer,
    groups: List<Group>,
    playingGroup: Int,
    playingChannel: Int,
    browseGroup: Int,
    onBrowseGroup: (Int) -> Unit,
    onSelect: (Int, Int) -> Unit,
    sourceName: String,
    elapsedSec: Int,
    buffering: Boolean,
    playing: Boolean,
    playError: String?,
    onPlayPause: () -> Unit,
    onExit: () -> Unit,
    /** true = 竖屏全屏，false = 横屏全屏 */
    portrait: Boolean = false
) {
    val elapsedText = "%02d:%02d:%02d".format(elapsedSec / 3600, (elapsedSec / 60) % 60, elapsedSec % 60)
    val currentCh = groups.getOrNull(playingGroup)?.channel?.getOrNull(playingChannel)
    val currentChannelName = currentCh?.name ?: ""

    // 控制条显隐交给 PlayerView controller（6s 自动收起，点播同款）；这里只管频道抽屉
    var drawerOpen by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onExit,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,   // 去掉默认窄卡片宽度 → 铺满整屏
            decorFitsSystemWindows = false,     // 内容延伸到系统栏后面
            dismissOnClickOutside = false
        )
    ) {
        // Dialog 窗口级沉浸式：与点播 Activity 的 enterImmersive 完全同源
        val composeView = LocalView.current
        // key 里带 portrait：横屏/竖屏全屏切换时需要重设 requestedOrientation，
        // 否则仍沿用上一次的朝向设置
        DisposableEffect(composeView, portrait) {
            val window = (composeView.parent as? DialogWindowProvider)?.window
            val original = activity.requestedOrientation
            if (window != null) {
                // 竖屏全屏保持设备当前朝向（不强制旋转），横屏全屏强制横屏
                activity.requestedOrientation = if (portrait) {
                    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                }
                WindowCompat.setDecorFitsSystemWindows(window, false)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    window.attributes = window.attributes.apply {
                        layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
                window.statusBarColor = android.graphics.Color.TRANSPARENT
                window.navigationBarColor = android.graphics.Color.TRANSPARENT
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                val controller = WindowInsetsControllerCompat(window, window.decorView)
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
            onDispose {
                if (window != null) {
                    val controller = WindowInsetsControllerCompat(window, window.decorView)
                    controller.show(WindowInsetsCompat.Type.systemBars())
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                activity.requestedOrientation = original
            }
        }

        BackHandler(onBack = onExit)

        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            // 播放器 + 点播同款控制条（view_doudou_player 自带 controller_layout_id=doudou_player_controller）
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    (android.view.LayoutInflater.from(ctx)
                        .inflate(R.layout.view_doudou_player, null) as PlayerView).apply {
                        this.player = exoPlayer
                        // 与小窗口保持一致：显式设置 resizeMode，避免布局文件缺省时行为不一致
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        useController = true
                        controllerShowTimeoutMs = 6_000
                        controllerAutoShow = true
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                        // 加载图标唯一：由控制条自带 buffering 展示，页面不再叠 spinner
                        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                        // 胶囊底品牌化：doudou_pill_bg 的焦点色随当前色板走
                        PlayerPillBackground.applyTo(this)

                        findViewById<TextView>(R.id.doudou_title)?.text =
                            if (sourceName.isNotBlank()) "$currentChannelName · $sourceName" else currentChannelName
                        // 直播无进度概念：隐藏 SeekBar，时间位显示「已直播时长 / LIVE」
                        findViewById<View>(androidx.media3.ui.R.id.exo_progress)?.visibility = View.GONE
                        findViewById<TextView>(androidx.media3.ui.R.id.exo_position)?.text = elapsedText
                        findViewById<TextView>(androidx.media3.ui.R.id.exo_duration)?.text = "LIVE"
                        findViewById<View>(R.id.doudou_back)?.setOnClickListener { onExit() }
                        findViewById<View>(R.id.doudou_aspect)?.visibility = View.GONE
                        // 直播无倍速/音轨/字幕/跳过/解码/锁屏
                        listOf(
                            R.id.doudou_speed, R.id.doudou_audio, R.id.doudou_subtitle,
                            R.id.doudou_intro_skip, R.id.doudou_decode, R.id.doudou_lock
                        ).forEach { id -> findViewById<View>(id)?.visibility = View.GONE }
                        // 选集位 → 频道列表抽屉
                        findViewById<View>(R.id.doudou_episodes)?.apply {
                            visibility = View.VISIBLE
                            setOnClickListener { drawerOpen = !drawerOpen }
                        }
                        findViewById<View>(R.id.doudou_prev_episode)?.setOnClickListener {
                            onSelect(playingGroup, (playingChannel - 1).coerceAtLeast(0))
                        }
                        findViewById<View>(R.id.doudou_next_episode)?.setOnClickListener {
                            val max = (groups.getOrNull(playingGroup)?.channel?.size ?: 1) - 1
                            onSelect(playingGroup, (playingChannel + 1).coerceAtMost(max))
                        }
                        findViewById<View>(R.id.doudou_orientation)?.setOnClickListener { onExit() }
                        // 播放/暂停：与点播相同的手动接线（图标随状态切换）
                        findViewById<ImageView>(R.id.doudou_play_pause)?.apply {
                            setOnClickListener { onPlayPause() }
                        }
                    }
                },
                // 每次都重新设置 player，确保从小窗口切换到全屏时 surface 正确绑定
                update = { pv ->
                    pv.player = exoPlayer
                    pv.findViewById<TextView>(R.id.doudou_title)?.text =
                        if (sourceName.isNotBlank()) "$currentChannelName · $sourceName" else currentChannelName
                    pv.findViewById<TextView>(androidx.media3.ui.R.id.exo_position)?.text = elapsedText
                    pv.findViewById<ImageView>(R.id.doudou_play_pause)?.setImageResource(
                        if (playing) R.drawable.doudou_ic_pause else R.drawable.doudou_ic_play
                    )
                }
            )

            // 频道抽屉：横屏从右侧滑出，竖屏从底部升起（竖屏宽度窄，
            // 300dp 的右侧抽屉会盖住大半个画面）
            AnimatedVisibility(
                visible = drawerOpen,
                enter = if (portrait) fadeIn() + slideInVertically(initialOffsetY = { it / 4 })
                        else fadeIn() + slideInVertically(initialOffsetY = { -it / 4 }),
                exit = if (portrait) fadeOut() + slideOutVertically(targetOffsetY = { it / 4 })
                       else fadeOut() + slideOutVertically(targetOffsetY = { -it / 4 }),
                modifier = if (portrait) {
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(8.dp)
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                } else {
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 8.dp, bottom = 8.dp, end = 8.dp)
                        .width(300.dp)
                }
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(Radius.Lg)
                        .background(Color(0xE6_00_00_00.toInt()))
                        .border(1.dp, Color.White.copy(alpha = 0.1f), Radius.Lg)
                        .clickable(
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() }
                        ) { }
                ) {
                    Column {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "频道",
                                color = Color.White, fontSize = 15.sp, fontWeight = FontWeight(700),
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                            Spacer(Modifier.weight(1f))
                            Box(
                                Modifier
                                    .heightIn(min = 44.dp)
                                    .clickable(
                                        indication = null,
                                        interactionSource = remember { MutableInteractionSource() }
                                    ) { drawerOpen = false }
                                    .padding(horizontal = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "关闭",
                                    color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp
                                )
                            }
                        }
                        val tabState = rememberLazyListState()
                        LazyRow(
                            state = tabState,
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            itemsIndexed(groups) { idx, g ->
                                val selected = idx == browseGroup
                                Text(
                                    g.name,
                                    color = if (selected) AppColors.BrandSoft else Color.White.copy(alpha = 0.6f),
                                    fontSize = 12.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier
                                        .clip(Radius.Md)
                                        .background(if (selected) AppColors.Brand.copy(alpha = 0.14f) else Color.Transparent)
                                        .clickable(
                                            indication = null,
                                            interactionSource = remember { MutableInteractionSource() }
                                        ) { onBrowseGroup(idx) }
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                        LazyColumn(
                            modifier = Modifier.height(280.dp),
                            contentPadding = PaddingValues(vertical = 6.dp)
                        ) {
                            val safeBrowse = browseGroup.coerceIn(0, (groups.size - 1).coerceAtLeast(0))
                            val g = groups.getOrNull(safeBrowse)
                            if (g != null) {
                                itemsIndexed(g.channel) { idx, ch ->
                                    val isPlaying = safeBrowse == playingGroup && idx == playingChannel
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .background(if (isPlaying) AppColors.Brand.copy(alpha = 0.14f) else Color.Transparent)
                                            .clickable(
                                                indication = null,
                                                interactionSource = remember { MutableInteractionSource() }
                                            ) { onSelect(safeBrowse, idx); drawerOpen = false }
                                            .padding(horizontal = 16.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            ch.number.ifBlank { "—" },
                                            color = if (isPlaying) AppColors.BrandSoft else Color.White.copy(alpha = 0.45f),
                                            fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.width(28.dp)
                                        )
                                        Text(
                                            ch.name,
                                            color = if (isPlaying) AppColors.BrandSoft else Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = if (isPlaying) FontWeight.SemiBold else FontWeight.Normal,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 缓冲加载图标由点播控制条统一展示（SHOW_BUFFERING_WHEN_PLAYING），页面不再叠第二枚
            // 失败状态
            AnimatedVisibility(visible = playError != null, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.Center)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("⚠", color = AppColors.Danger, fontSize = 24.sp)
                    Text("该频道暂时无法播放", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

// ============================================================================
// 内嵌形态（非全屏）
// ============================================================================

@UnstableApi
@Composable
private fun PhoneLiveContent(
    groups: List<Group>,
    playingGroup: Int, playingChannel: Int,
    browseGroup: Int, onBrowseGroup: (Int) -> Unit,
    onSelect: (Int, Int) -> Unit,
    onEnterFullscreen: () -> Unit,
    onEnterPortraitFullscreen: () -> Unit,
    fullscreen: Boolean,
    sourceName: String,
    elapsedSec: Int,
    buffering: Boolean,
    playing: Boolean,
    playError: String?,
    exoPlayer: ExoPlayer,
    onSourceClick: () -> Unit,
    onPlayPause: () -> Unit
) {
    val elapsedText = "%02d:%02d:%02d".format(elapsedSec / 3600, (elapsedSec / 60) % 60, elapsedSec % 60)
    val currentCh = groups.getOrNull(playingGroup)?.channel?.getOrNull(playingChannel)

    Column(Modifier.fillMaxSize()) {
        // 顶栏：LIVE 徽标 + 标题 + 源切换
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(AppColors.Brand)
                    .padding(horizontal = 10.dp, vertical = 3.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(5.dp).clip(RoundedCornerShape(50)).background(AppColors.OnBrand))
                    Text("LIVE", color = AppColors.OnBrand, fontSize = 9.5.sp, fontWeight = FontWeight(700), letterSpacing = 1.5.sp)
                }
            }
            Spacer(Modifier.width(10.dp))
            Text("直播", color = AppColors.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight(700))
            Spacer(Modifier.weight(1f))
            // 源切换胶囊：轻量玻璃质感（半透明中性底 + 细描边），不再用品牌红实底 ——
            // 左侧 LIVE 徽标已经是品牌红，右边再来一块红就是两块红打架；
            // 文案只留来源名 + 下箭头，去掉「直播源」前缀（页面标题已经是「直播」），
            // 来源名跟随内容自适应宽度（原来固定 96dp，短名留白、长名被砍一半还撑长按钮）
            Box(
                Modifier
                    .heightIn(min = 44.dp)
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() }
                    ) { onSourceClick() },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .phoneGlass(RoundedCornerShape(999.dp), Modifier.background(AppColors.GlassBase)
                        .border(1.dp, AppColors.Hairline, RoundedCornerShape(999.dp)), dense = true)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            Icons.Filled.LiveTv,
                            contentDescription = null,
                            tint = AppColors.BrandInk,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            sourceName.ifBlank { "未配置" },
                            color = AppColors.TextPrimary,
                            fontSize = 12.sp, fontWeight = FontWeight(600),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 96.dp)
                        )
                        Icon(
                            Icons.Filled.KeyboardArrowDown,
                            contentDescription = null,
                            tint = AppColors.TextSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }

        // ---------- 内嵌播放器 16:9 ----------
        Box(
            Modifier
                .fillMaxWidth()
                .height(200.dp)
                .background(Color.Black)
        ) {
            // key(fullscreen)：全屏 Dialog 打开时它的 PlayerView 会夺走 exoPlayer 的 surface；
            // 全屏关闭后内嵌 PlayerView 的 update 块再设同一引用，Media3 setPlayer 是幂等的
            // （if this.player === player return），不会重新绑 surface。
            // key 变化会让 AndroidView 销毁旧 PlayerView、重建 factory、首次 setPlayer 正确绑定。
            key(fullscreen) {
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
                    update = { pv -> pv.player = exoPlayer }
                )
            }

            // 底部控制条
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.7f)))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(onClick = onPlayPause) {
                    Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "播放/暂停", tint = Color.White)
                }
                Text(elapsedText, color = Color.White.copy(alpha = 0.7f), fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.weight(1f))
                Text(
                    if (buffering && !playing) "缓冲中…" else if (playing) currentCh?.name ?: "" else "已暂停",
                    color = Color.White.copy(alpha = 0.7f), fontSize = 11.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(120.dp)
                )
                Spacer(Modifier.width(6.dp))
                // 竖屏全屏按钮（图标）：在横屏全屏左侧，两者都只保留图标、不带文字
                Image(
                    painter = painterResource(R.drawable.doudou_ic_fullscreen_portrait),
                    contentDescription = "竖屏全屏",
                    modifier = Modifier
                        .clip(Radius.Md)
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable(
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() }
                        ) { onEnterPortraitFullscreen() }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .size(14.dp)
                )
                Spacer(Modifier.width(4.dp))
                // 横屏全屏按钮：与点播播放器同款图标资源 doudou_ic_fullscreen，保证两端控件视觉统一
                Image(
                    painter = painterResource(R.drawable.doudou_ic_fullscreen),
                    contentDescription = "全屏",
                    modifier = Modifier
                        .clip(Radius.Md)
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable(
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() }
                        ) { onEnterFullscreen() }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .size(14.dp)
                )
            }

            // 缓冲指示（条件渲染，避免 AnimatedVisibility 作用域重载冲突）
            if (buffering && !playing) {
                Box(
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = AppColors.Brand, modifier = Modifier.size(26.dp))
                }
            }
        }

        // ---------- 频道列表 ----------
        PhoneChannelList(
            modifier = Modifier.fillMaxWidth().weight(1f),
            groups = groups,
            browseGroup = browseGroup,
            playingGroup = playingGroup,
            playingChannel = playingChannel,
            onBrowseGroup = onBrowseGroup,
            onSelect = onSelect
        )
    }
}

// ============================================================================
// 频道列表
// ============================================================================

@Composable
private fun PhoneChannelList(
    modifier: Modifier = Modifier,
    groups: List<Group>,
    browseGroup: Int,
    playingGroup: Int,
    playingChannel: Int,
    onBrowseGroup: (Int) -> Unit,
    onSelect: (Int, Int) -> Unit
) {
    Column(modifier) {
        val tabState = rememberLazyListState()
        LazyRow(
            state = tabState,
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            itemsIndexed(groups) { idx, g ->
                val selected = idx == browseGroup
                Box(
                    Modifier
                        .clip(Radius.Md)
                        .background(if (selected) AppColors.Brand.copy(alpha = 0.14f) else Color.Transparent)
                        .clickable(
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() }
                        ) { onBrowseGroup(idx) }
                        .border(
                            if (selected) 1.dp else 0.dp,
                            if (selected) AppColors.Brand.copy(alpha = 0.35f) else Color.Transparent,
                            Radius.Md
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        g.name,
                        color = if (selected) AppColors.BrandInk else AppColors.TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }
        }

        val safeBrowse = browseGroup.coerceIn(0, (groups.size - 1).coerceAtLeast(0))
        val currentGroup = groups.getOrNull(safeBrowse)
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(top = 6.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 110.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (currentGroup != null) {
                itemsIndexed(currentGroup.channel) { idx, ch ->
                    val playing = safeBrowse == playingGroup && idx == playingChannel
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .padding(horizontal = 14.dp, vertical = 2.dp)
                            .clip(Radius.Md)
                            .background(if (playing) AppColors.Brand.copy(alpha = 0.12f) else Color.Transparent)
                            .clickable(
                                indication = null,
                                interactionSource = remember { MutableInteractionSource() }
                            ) { onSelect(safeBrowse, idx) }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                ch.number.ifBlank { "—" },
                                color = if (playing) AppColors.BrandInk else AppColors.TextTertiary,
                                fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.width(28.dp)
                            )
                            Text(
                                ch.name,
                                color = if (playing) AppColors.BrandInk else AppColors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (playing) PlayingEq()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayingEq() {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        listOf(4, 10, 6).forEachIndexed { i, base ->
            val anim by animateFloatAsState(
                targetValue = 0.8f,
                animationSpec = infiniteRepeatable(
                    tween(300 + i * 120, easing = androidx.compose.animation.core.LinearEasing),
                    RepeatMode.Reverse
                ),
                label = "peq$i"
            )
            Box(
                Modifier
                    .width(2.5.dp)
                    .height((base + anim * 6).dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(AppColors.Brand.copy(alpha = 0.35f + anim * 0.5f))
            )
        }
    }
}

@Composable
private fun PhoneEmpty(onGoSources: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("📺", fontSize = 56.sp)
        Spacer(Modifier.height(16.dp))
        Text("还没有直播源", color = AppColors.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight(600))
        Spacer(Modifier.height(6.dp))
        Text(
            "直播链路已并入「来源」页统一管理，前往来源页选择「直播源」类型即可录入",
            color = AppColors.TextSecondary, fontSize = 13.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Spacer(Modifier.height(20.dp))
        Box(
            Modifier.clip(Radius.Md).background(AppColors.Brand).clickable(
                indication = null, interactionSource = remember { MutableInteractionSource() }
            ) { onGoSources() }.padding(horizontal = 28.dp, vertical = 12.dp)
        ) {
            Text("前往来源页录入", color = AppColors.OnBrand, fontSize = 15.sp, fontWeight = FontWeight(600))
        }
    }
}

@Composable
private fun PhoneError(msg: String, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("⚠", fontSize = 48.sp, color = AppColors.Danger)
        Spacer(Modifier.height(16.dp))
        Text("加载失败", color = AppColors.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight(600))
        Spacer(Modifier.height(6.dp))
        Text(msg, color = AppColors.TextSecondary, fontSize = 13.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        Box(
            Modifier.clip(Radius.Md).background(AppColors.SurfaceHi).border(1.dp, AppColors.Hairline, Radius.Md).clickable(
                indication = null, interactionSource = remember { MutableInteractionSource() }
            ) { onRetry() }.padding(horizontal = 24.dp, vertical = 12.dp)
        ) {
            Text("重新加载", color = AppColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight(600))
        }
    }
}

/**
 * 手机端直播源选择弹窗（平铺版）：
 * 不分组 —— 所有直播源排成一列，当前启用项直接在行尾标「启用」；
 * 固定高度 + 列表滚动（超出部分上滑查看），样式与全局弹窗一致。
 */
@Composable
private fun PhoneLiveSourcePicker(
    sources: List<LiveSourcePrefs.LiveSource>,
    currentUrl: String,
    onPick: (LiveSourcePrefs.LiveSource) -> Unit,
    onDismiss: () -> Unit
) {
    androidx.activity.compose.BackHandler(onBack = onDismiss)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() }
            ) { onDismiss() },
        contentAlignment = Alignment.Center
    ) {
        // 卡片：拦截点击穿透；固定高度，内容超出仅垂直滚动
        Column(
            Modifier
                .fillMaxWidth(0.84f)
                .height(460.dp)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                .phoneGlass(
                    androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
                    Modifier.background(AppColors.SurfaceHi),
                    dense = true
                )
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() }
                ) { }
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("切换直播源", color = AppColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight(700))
                Spacer(Modifier.weight(1f))
                Text("${sources.size} 个可用", color = AppColors.TextTertiary, fontSize = 11.5.sp)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(AppColors.Hairline))
            if (sources.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("暂无可用直播源", color = AppColors.TextTertiary, fontSize = 13.sp)
                }
            } else {
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    itemsIndexed(sources) { _, s ->
                        val selected = s.url == currentUrl
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable(
                                    indication = null,
                                    interactionSource = remember { MutableInteractionSource() }
                                ) { onPick(s) }
                                .padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    s.name,
                                    color = if (selected) AppColors.BrandInk else AppColors.TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = if (selected) FontWeight(600) else FontWeight.Normal,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    s.url,
                                    color = AppColors.TextTertiary, fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            // 启用状态直接标在行尾，不再单独分组，节省纵向空间
                            if (selected) {
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(AppColors.Brand.copy(alpha = 0.14f))
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Text("启用", color = AppColors.BrandInk, fontSize = 10.5.sp, fontWeight = FontWeight(700))
                                }
                            }
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(AppColors.Hairline))
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 11.dp)) {
                Text("点选即切换 · 点击空白处关闭", color = AppColors.TextTertiary, fontSize = 11.sp)
            }
        }
    }
}
