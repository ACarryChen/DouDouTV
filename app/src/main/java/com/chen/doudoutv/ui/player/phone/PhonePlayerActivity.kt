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
import com.chen.doudoutv.AppGraph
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
import com.chen.doudoutv.player.cast.DlnaDevice
import com.chen.doudoutv.player.cast.LocalCastProxy
import com.chen.doudoutv.ui.components.usesSourceEpisodeName
import com.chen.doudoutv.core.fmtIntroMs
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

/**
 * 播放页（触摸 + 遥控器双形态）。
 *
 * 控制条不再由 Compose 浮层绘制，而是通过 [PlayerView] 的 controller_layout_id
 * 直接挂在播放器本体里（[R.layout.doudou_player_controller]）：
 * 播放/暂停、快退快进、seek bar、倍速、字幕、画面比例、上下集、选集
 * 全部是同一个控制条内的按钮，随控制条一起显隐，手机触摸与遥控器都能用。
 *
 * 手势：左右滑动快进/快退（带目标时间预览）；遥控器左右键在控制条隐藏时快进/快退。
 *
 * 支持：倍速、音轨/字幕轨道选择、字幕背景透明度与字号、画面比例、
 * 横竖屏切换、同剧集自动连播、选集、继续观看进度保存。
 */
@UnstableApi
class PhonePlayerActivity : ComponentActivity() {

    internal var player: ExoPlayer? = null
    internal var playerView: PlayerView? = null

    /**
     * FongMi 播放器舱内核（Prefs.playerKernel = fongmi 档）的持有者。
     * PlayerManager 全程一份，切集/换源直接 start() 换 MediaItem；
     * [player] 在 fongmi 档下指向 manager 的底层 ExoPlayer，全部既有 UI 交互
     * （seek/倍速/轨道/进度保存）零改动复用。
     */
    internal var manager: PlayerManager? = null

    /** 内核档位在进入本页时定格：设置页改了要重进播放器才生效 */
    internal val useFongmiKernel = Prefs.playerKernel == Prefs.KERNEL_FONGMI

    internal val current: MediaEntity? get() = playback.current
    /** 进度落盘规则见 [ProgressWriter]：与电视端共用一套，装载中不写、5 秒节流 */
    internal val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal val saveRepo by lazy { AppGraph.of(applicationContext).library }
    internal val progressWriter = ProgressWriter(
        scope = saveScope,
        write = { id, pos, dur -> saveRepo.persistPlaybackProgress(id, pos, dur) },
    )

    internal lateinit var prefs: SharedPreferences

    internal val engine: PlaybackEngine by lazy {
        if (useFongmiKernel) PhoneFongmiEngine() else PhoneClassicEngine()
    }

    internal val playback: PlaybackController by lazy {
        PlaybackController(
            scope = lifecycleScope,
            resolver = PlayUrlResolver { item, forceRefresh ->
                AppGraph.of(applicationContext).playback.resolveTvBoxPlayUrl(item, forceRefresh)
            },
            engine = engine,
            callbacks = object : PlaybackController.Callbacks {
                override fun onLoadingChanged(loading: Boolean) {
                    this@PhonePlayerActivity.loading = loading
                    applyLoadingViews()
                }

                override fun onCurrentChanged(item: MediaEntity, episodeSwitch: Boolean) {
                    titleState = displayTitle(item)
                    titleView?.text = titleState
                    refreshPlaybackNotification()
                    if (episodeSwitch) {
                        updateEpisodeButtons()
                        bufferHint = null
                    }
                }

                override fun onIntroConfigChanged(
                    introSkipMs: Long,
                    outroPositionMs: Long,
                    skips: List<TvBoxClient.VodSkip>,
                ) {
                    updateIntroButton()
                }

                override fun onToast(text: String, isError: Boolean) {
                    showToast(text, isError)
                }

                override fun onIntroSkipped(jumpMs: Long) {
                    showToast("已跳过片头")
                }

                override fun onOutroCountdown(seconds: Long) {
                    setToastNow("即将跳过片尾 ${seconds}秒")
                }

                override fun onOutroClearCountdown() {
                    if (toastState?.text?.startsWith("即将跳过片尾") == true) setToastNow(null)
                }
            },
            progressWriter = progressWriter,
            skipEnabled = { Prefs.skipIntroEnabled },
            speed = { speedState },
            loadIntroMs = { key ->
                runCatching { AppGraph.of(applicationContext).library.shellOf(key)?.introSkipMs ?: 0L }
                    .getOrDefault(0L)
            },
            loadOutroMs = { key -> prefs.getLong(IntroOutroPolicy.outroKey(key), 0L) },
            saveIntroMs = { key, ms ->
                runCatching { AppGraph.of(applicationContext).library.setIntroSkip(key, ms) }
                    .getOrDefault(false)
            },
            saveOutroMs = { key, ms ->
                prefs.edit().putLong(IntroOutroPolicy.outroKey(key), ms).apply()
            },
            embyStart = { id -> if (::embyReporter.isInitialized) embyReporter.start(id) },
            embyStop = { if (::embyReporter.isInitialized) embyReporter.stop() },
            prefetchUrl = { ep -> AppGraph.of(applicationContext).playback.resolveTvBoxPlayUrl(ep) },
        )
    }

    internal var titleState by mutableStateOf("")

    /** 当前正在显示的 toast（PlayerScreen 顶部条）；单条消息结构见文件尾 [ToastMsg] */
    internal var toastState by mutableStateOf<ToastMsg?>(null)

    /** 排队中的 toast：当前条目（尤其错误）显示完才轮显下一条，避免互相覆盖 */
    internal val toastQueue = ArrayDeque<ToastMsg>()

    /**
     * 发一条 toast：错误类优先（可打断正在显示的普通提示，被顶掉的原提示排回队首，不丢），
     * 其余一律排队尾；队列内做同文本去重，防倒计时类高频消息积压。
     * 全部调用点都在主线程，队列无并发。
     */
    internal fun showToast(text: String, isError: Boolean = false) {
        val cur = toastState
        when {
            cur == null -> toastState = ToastMsg(text, isError)
            isError && !cur.isError -> {
                toastQueue.addFirst(cur)
                toastState = ToastMsg(text, true)
            }
            else -> {
                toastQueue.removeAll { it.text == text }
                toastQueue.addLast(ToastMsg(text, isError))
            }
        }
    }

    /**
     * 直接替换/清除当前显示的提示（不排队）：「即将跳过片尾 N 秒」这类每秒自刷新的
     * 滚动文本专用；传 null 清除当前提示并立即轮显队列下一条。
     */
    internal fun setToastNow(text: String?) {
        toastState = text?.let { ToastMsg(it, false) } ?: toastQueue.removeFirstOrNull()
    }

    /**
     * 装载态：进入播放器到首帧上屏、以及每次切集到新一集首帧之间为 true。
     *
     * 不加这层遮罩时，解析直链那几秒 SurfaceView 还挂着**上一集的最后一帧**，
     * 标题却已经换成新一集，看着就像卡死；`Player.stop()` 又不清得掉那一帧，只能自己盖。
     * 只改这个字段没用，要走回调里的 applyLoadingViews —— 黑幕和转圈是播放器里的原生 View。
     */
    internal var loading = true

    /** 装载黑幕：挂在 PlayerView 的画面框里，只盖画面，不盖控制条 */
    internal var shutterView: View? = null

    /** 装载转圈：平台 ProgressBar，与 PlayerView 缓冲时那个是同款控件 */
    internal var loadingBar: View? = null

    /** 解析期由点击强行叫出的控制条：首帧上屏后撤掉；用户自己开着的控制条不受影响 */
    internal var controllerShownWhileLoading = false

    /** 拖动进度时的目标时间提示（只是提示，不是控制条） */
    internal var seekPreview by mutableStateOf<String?>(null)
    internal var seekPreviewJob: Job? = null

    /**
     * 缓冲提示（非空 = 正在「想播但没数据」），与 TV 端同一套文案。
     * 高码率原码资源在低带宽下会长时间不起播，画面看着就是「卡死」；
     * 把已缓冲秒数和这条流需要的码率摊出来，用户才能分辨是网速不够还是片子坏了。
     */
    internal var bufferHint by mutableStateOf<String?>(null)
    internal var bufferJob: Job? = null

    /** 缓冲下载速度（字节/秒），-1 表示还没算出来 */
    internal var downloadBps = -1L

    /** 网速采样窗口起点（SystemClock） */
    internal var speedWindowAt = 0L

    /** 网速采样窗口起点累计字节 */
    internal var speedWindowBytes = 0L

    internal var speedState by mutableStateOf(1f)

    internal var screenLocked = false
    internal var lockView: ImageView? = null
    internal val gestureHandler = Handler(Looper.getMainLooper())
    internal var longPressRunnable: Runnable? = null
    internal var longPressActive = false
    internal var longPressHintVisible by mutableStateOf(false)
    internal var speedBeforeLongPress: Float? = null

    /** 0=适应 1=铺满 2=缩放 */
    internal var resizeModeState by mutableStateOf(0)

    internal var subtitleBgAlpha by mutableStateOf(DEFAULT_SUBTITLE_BG_ALPHA)
    internal var subtitleTextSize by mutableStateOf(DEFAULT_SUBTITLE_TEXT_SIZE)

    internal var showAudioDialog by mutableStateOf(false)
    internal var showSubtitleDialog by mutableStateOf(false)
    internal var showSubtitleStyleDialog by mutableStateOf(false)
    internal var showEpisodeDialog by mutableStateOf(false)

    /** 片头|片尾 弹框门控：与字幕/选集弹框同档样式 */
    internal var showSkipChooser by mutableStateOf(false)
    internal var showIntroConfig by mutableStateOf(false)
    internal var showOutroConfig by mutableStateOf(false)

    /** 当前剧集的全部分集，用于选集/上下集 */
    internal var episodeList: List<MediaEntity>
        get() = playback.episodes
        set(value) { playback.episodes = value }

    internal var titleView: TextView? = null
    internal var speedView: TextView? = null
    internal var aspectView: TextView? = null
    internal var decodeView: TextView? = null
    internal var orientationView: ImageView? = null
    internal var prevEpisodeView: TextView? = null
    internal var nextEpisodeView: TextView? = null
    internal var episodesView: TextView? = null
    internal var playPauseView: ImageView? = null

    /** 功能栏「设片头」按钮（剧集 + 全局开关开启才显示） */
    internal var introView: TextView? = null

    /** 右上角后台播放 / 画中画按钮及后台播放开关 */
    internal var bgPlayView: ImageView? = null
    internal var pipView: ImageView? = null
    internal var backgroundPlayEnabled by mutableStateOf(false)

    /** 退出画中画后的「是不是被关掉了」复查任务 */
    internal var pipDismissJob: Job? = null

    /** 投屏：右上角随控制条显隐的按钮与设备选择/连接状态 */
    internal var castView: ImageView? = null
    internal var castDevice by mutableStateOf<DlnaDevice?>(null)
    internal var showCastDialog by mutableStateOf(false)
    internal var castDevices by mutableStateOf<List<DlnaDevice>>(emptyList())
    internal var castScanning by mutableStateOf(false)
    internal var castConnecting by mutableStateOf(false)
    internal var castError by mutableStateOf<String?>(null)
    internal var castScanJob: Job? = null
    internal var castConnectJob: Job? = null
    internal var castProxy: LocalCastProxy? = null

    /** 剧集壳行手动配置的片头时长（毫秒），0=未配置 */
    internal val introSkipMs: Long get() = playback.introSkipMs

    /**
     * 剧集片尾绝对位置（毫秒）：用户点击"设置片尾"时的当前播放位置。
     * 播到距此位置剩 5 秒时开始顶部倒计时提示，播到此位置自动切下一集。
     * 0=未配置。按 seriesKey 存 player_prefs（片头走剧集壳行，片尾只在播放器里用，不进库）。
     */
    internal val outroPositionMs: Long get() = playback.outroPositionMs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 播放器恒暗：在组合发生前置位（Main 的 onResume 会写回手机档），避免首帧闪浅色控制层
        AppColors.darkUi = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // 手机端默认进入横屏全屏，不用等用户点按钮
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        enterImmersive()

        // Emby 会话：心跳跟页面生命周期，收尾走 saveScope（页面销毁后还要把停播发出去）
        embyReporter = EmbySessionReporter(
            scope = lifecycleScope,
            stopScope = saveScope,
            probe = ::embySnapshot,
            reportStart = { id, pos -> saveRepo.reportPlaybackStartToEmby(id, pos) },
            reportProgress = { id, pos, paused -> saveRepo.reportPlaybackProgressToEmby(id, pos, paused) },
            reportStopped = { id, pos, dur -> saveRepo.reportPlaybackStoppedToEmby(id, pos, dur) },
        )

        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        subtitleBgAlpha = prefs.getFloat(KEY_SUBTITLE_BG_ALPHA, DEFAULT_SUBTITLE_BG_ALPHA)
        subtitleTextSize = prefs.getFloat(KEY_SUBTITLE_TEXT_SIZE, DEFAULT_SUBTITLE_TEXT_SIZE)

        val mediaId = intent.getLongExtra(EXTRA_MEDIA_ID, 0L)
        if (mediaId == 0L) {
            finish()
            return
        }

        installPlaybackNotificationBridge()
        setContent { PhonePlayerContent() }

        lifecycleScope.launch {
            val graph = AppGraph.of(this@PhonePlayerActivity)
            val item = graph.library.getMedia(mediaId)
            if (item == null) {
                showToast("条目不存在", isError = true)
                return@launch
            }
            // 提前从 Room 查 source token 构造 header —— 第二个 Emby 源严格鉴权需要 X-Emby-Authorization
            val headers = buildMap {
                val source = runCatching { graph.sources.getSource(item.sourceId) }.getOrNull()
                if (source?.token?.isNotBlank() == true) {
                    put("X-Emby-Authorization", "MediaBrowser Token=\"${source.token}\"")
                }
            }
            titleState = displayTitle(item)
            playback.startInitial(item, headers)
            loadEpisodes(item)
        }
    }

    /**
     * 绑定播放器内置控制条上的自定义按钮。
     * 播放/暂停、快退快进、seek bar 由 Media3 自己处理；
     * 这里只处理倍速、字幕、比例、上下集、选集这些额外功能。
     */
    internal fun bindController(view: PlayerView) {
        // 胶囊底品牌化：controller 布局 inflate 完就替换，让 doudou_pill_bg 的焦点色随色板走
        PlayerPillBackground.applyTo(view)
        titleView = view.findViewById(R.id.doudou_title)
        speedView = view.findViewById(R.id.doudou_speed)
        aspectView = view.findViewById(R.id.doudou_aspect)
        decodeView = view.findViewById(R.id.doudou_decode)
        orientationView = view.findViewById(R.id.doudou_orientation)
        prevEpisodeView = view.findViewById(R.id.doudou_prev_episode)
        nextEpisodeView = view.findViewById(R.id.doudou_next_episode)
        episodesView = view.findViewById(R.id.doudou_episodes)
        playPauseView = view.findViewById(R.id.doudou_play_pause)
        introView = view.findViewById(R.id.doudou_intro_skip)
        lockView = view.findViewById(R.id.doudou_lock)
        bgPlayView = view.findViewById(R.id.doudou_bg_play)
        pipView = view.findViewById(R.id.doudou_pip)
        castView = view.findViewById(R.id.doudou_cast)

        titleView?.text = titleState
        speedView?.text = formatSpeed(speedState)
        aspectView?.text = aspectLabel()
        orientationView?.setImageResource(orientationIcon())
        updatePlayPauseLabel()

        view.findViewById<View>(R.id.doudou_back).setOnClickListener { finish() }
        speedView?.setOnClickListener { cycleSpeed() }
        aspectView?.setOnClickListener { cycleAspect() }
        orientationView?.setOnClickListener { toggleOrientation() }
        view.findViewById<View>(R.id.doudou_audio).setOnClickListener {
            showAudioDialog = true
        }
        view.findViewById<View>(R.id.doudou_subtitle).setOnClickListener {
            showSubtitleDialog = true
        }
        prevEpisodeView?.setOnClickListener { playPrevious() }
        nextEpisodeView?.setOnClickListener { playNext() }
        episodesView?.setOnClickListener {
            if (episodeList.isNotEmpty()) showEpisodeDialog = true
        }
        introView?.setOnClickListener { onSkipClick() }
        lockView?.setOnClickListener { applyScreenLock(!screenLocked) }
        bgPlayView?.setOnClickListener { onBackgroundPlayClick() }
        pipView?.setOnClickListener { onPipClick() }
        castView?.setOnClickListener { onCastClick() }
        updateCastButton()
        updateBackgroundPlayButton()
        updatePipButton()
        view.controllerAutoShow = false
        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
            if (screenLocked && visibility == View.VISIBLE) {
                view.hideController()
            } else {
                updateLockVisibility(visibility == View.VISIBLE)
            }
        })
        updateLockVisibility(false)

        // 底部栏首位：播放暂停（快退/快进已移到左右滑动手势）
        playPauseView?.setOnClickListener {
            val p = player ?: return@setOnClickListener
            if (p.isPlaying) p.pause() else p.play()
            updatePlayPauseLabel()
        }

        // 遥控器：控制条显示后不要过快自动隐藏，方便选择上下集
        view.controllerShowTimeoutMs = 5_000
        updateEpisodeButtons()
        updateIntroButton()
        startSkipTicker()

        buildLoadingViews(view)
    }

    /**
     * 装载用的黑幕与转圈。
     *
     * 黑幕挂进 PlayerView 的**画面框**（AspectRatioFrameLayout）而不是根节点：
     * 根节点上的兄弟是按顺序叠放的，挂根节点会连控制条一起盖住，装载中点屏幕就没反应了。
     * 转圈用平台 ProgressBar，和 PlayerView 缓冲时自己弹出来的那个是同款控件；
     * 装载期把自带的缓冲圈关掉，免得两个圈同时出现在同一个位置。
     */
    internal fun buildLoadingViews(view: PlayerView) {
        val contentFrame =
            view.findViewById<ViewGroup>(androidx.media3.ui.R.id.exo_content_frame) ?: view
        shutterView = View(view.context).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        contentFrame.addView(shutterView)

        loadingBar = ProgressBar(view.context).apply {
            isIndeterminate = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }
        view.addView(loadingBar)
        applyLoadingViews()
    }

    internal fun applyLoadingViews() {
        val visibility = if (loading) View.VISIBLE else View.GONE
        shutterView?.visibility = visibility
        loadingBar?.visibility = visibility
        playerView?.setShowBuffering(
            if (loading) PlayerView.SHOW_BUFFERING_NEVER else PlayerView.SHOW_BUFFERING_WHEN_PLAYING
        )
        if (!loading && controllerShownWhileLoading) {
            // 解析期叫出的控制条不带自动隐藏（那会儿播放器还没建起来），出画了就该收回去
            controllerShownWhileLoading = false
            playerView?.hideController()
        }
    }

    internal fun applyScreenLock(locked: Boolean) {
        finishLongPress()
        screenLocked = locked
        lockView?.setImageResource(
            if (locked) R.drawable.doudou_ic_lock_open else R.drawable.doudou_ic_lock_closed
        )
        lockView?.contentDescription = if (locked) "解锁屏幕" else "锁定屏幕"
        if (locked) playerView?.hideController() else playerView?.showController()
        updateLockVisibility(!locked)
    }

    internal fun updateLockVisibility(controllerVisible: Boolean) {
        lockView?.visibility = if (screenLocked || controllerVisible) View.VISIBLE else View.GONE
    }

    /** 更新底部播放暂停按钮图标 */
    internal fun updatePlayPauseLabel() {
        val p = player ?: return
        playPauseView?.setImageResource(
            if (p.isPlaying) R.drawable.doudou_ic_pause else R.drawable.doudou_ic_play
        )
        refreshPipActions()
        refreshPlaybackNotification()
    }

    /** 更新硬解/软解标签（FongMi 内核用） */
    internal fun updateDecodeLabel(mgr: PlayerManager?) {
        val v = decodeView ?: return
        if (mgr == null || mgr.isReleased) return
        val decode = mgr.decode
        val label = if (decode == PlayerEngine.HARD) "硬解" else "软解"
        v.text = label
        v.setTextColor(
            if (decode == PlayerEngine.HARD) 0xFFBFFFFFF.toInt() else 0xFFF5B800.toInt()
        )
    }

    // ---------- PlaybackEngine 适配 ----------

    private inner class PhoneClassicEngine : PlaybackEngine {
        private var currentHeaders: Map<String, String> = emptyMap()

        override val hasPlayer: Boolean get() = player != null
        override val positionMs: Long get() = player?.currentPosition ?: 0L
        override val durationMs: Long get() = player?.duration ?: 0L
        override val bufferedPositionMs: Long get() = player?.bufferedPosition ?: 0L
        override val isPlaying: Boolean get() = player?.isPlaying == true

        override fun start(
            item: MediaEntity,
            url: String,
            headers: Map<String, String>,
            startPositionMs: Long,
            speed: Float,
        ): Boolean {
            if (player == null || headers != currentHeaders) {
                currentHeaders = headers
                // 必须先释放旧 player 再创建新的 —— SimpleCache 单例同一时刻只能被一个 player 引用
                PlayerFactory.release(player)
                player = null
                val p = PlayerFactory.createPhonePlayer(this@PhonePlayerActivity, headers)
                // 申请音频焦点并响应耳机拔出：后台播放时被其他应用抢占应自动暂停
                p.setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, true)
                p.setHandleAudioBecomingNoisy(true)
                player = p
                playerView?.player = p
                playerView?.controllerAutoShow = false
                playerView?.hideController()
                p.addListener(classicListener(p))
            }
            val p = player ?: return false
            p.setMediaItem(MediaItem.fromUri(url))
            p.prepare()
            if (startPositionMs > 3_000L) p.seekTo(startPositionMs)
            p.setPlaybackSpeed(speed)
            p.playWhenReady = true
            return true
        }

        override fun pause() {
            player?.pause()
        }

        override fun seekTo(positionMs: Long) {
            player?.seekTo(positionMs)
        }

        override fun release() {
            PlayerFactory.release(player)
            player = null
        }
    }

    private inner class PhoneFongmiEngine : PlaybackEngine {
        override val hasPlayer: Boolean get() = player != null || manager != null
        override val positionMs: Long get() = player?.currentPosition ?: 0L
        override val durationMs: Long get() = player?.duration ?: 0L
        override val bufferedPositionMs: Long get() = player?.bufferedPosition ?: 0L
        override val isPlaying: Boolean get() = player?.isPlaying == true

        override fun start(
            item: MediaEntity,
            url: String,
            headers: Map<String, String>,
            startPositionMs: Long,
            speed: Float,
        ): Boolean {
            startWithFongmiKernel(item, url, headers, startPositionMs, speed)
            return true
        }

        override fun pause() {
            player?.pause()
        }

        override fun seekTo(positionMs: Long) {
            player?.seekTo(positionMs)
        }

        override fun release() {
            // manager 拥有底层 ExoPlayer 的生命周期，统一走它的 release；
            // player 引用随之一并清掉，避免误走 PlayerFactory.release 双重释放
            manager?.release()
            manager = null
            player = null
        }
    }

    internal fun loadEpisodes(item: MediaEntity) {
        if (item.kind != MediaKind.EPISODE || item.seriesKey.isBlank()) {
            episodeList = emptyList()
            updateEpisodeButtons()
            return
        }
        lifecycleScope.launch {
            val list = runCatching {
                AppGraph.of(this@PhonePlayerActivity).library.episodes(item.seriesKey)
            }.getOrDefault(emptyList())
                // 与电视端同一口径：上下集/选集只在同一个网盘、同一条线路里走，
                // 否则「下一集」会跳到别的网盘（那一集常常还解析失败）。
                .filter { item.playSource.isBlank() || it.playSource == item.playSource }
                .filter { it.uri.isNotBlank() }
                .sortedWith(compareBy({ it.season }, { it.episode }))
            episodeList = list
            updateEpisodeButtons()
        }
    }

    internal fun updateEpisodeButtons() {
        val visible = current?.kind == MediaKind.EPISODE && episodeList.size > 1
        val visibility = if (visible) View.VISIBLE else View.GONE
        prevEpisodeView?.visibility = visibility
        nextEpisodeView?.visibility = visibility
        episodesView?.visibility = visibility

        val index = episodeIndex()
        prevEpisodeView?.isEnabled = index > 0
        prevEpisodeView?.alpha = if (index > 0) 1f else 0.4f
        nextEpisodeView?.isEnabled = index >= 0 && index < episodeList.size - 1
        nextEpisodeView?.alpha = if (index >= 0 && index < episodeList.size - 1) 1f else 0.4f
    }

    internal fun episodeIndex(): Int = EpisodeQueue.indexOf(episodeList, current?.id)

    internal lateinit var embyReporter: EmbySessionReporter

    /** 播放器状态快照：会话上报每 60 秒现取一次，不缓存旧播放器 */
    internal fun embySnapshot(): EmbySessionReporter.Snapshot? {
        val item = current ?: return null
        val p = player ?: return null
        return EmbySessionReporter.Snapshot(
            itemId = item.id,
            positionMs = p.currentPosition.coerceAtLeast(0L),
            durationMs = p.duration.takeIf { it > 0L } ?: 0L,
            isPlaying = p.isPlaying,
            loading = loading,
        )
    }

    internal fun enterImmersive() {
        // 边到边渲染：让内容延伸到状态栏 / 导航栏 / 挖孔区，
        // 否则横屏时系统会在摄像头那一侧留下一条黑带（cutout letterbox）。
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowInsetsControllerCompat(window, window.decorView).let { c ->
            c.hide(WindowInsetsCompat.Type.systemBars())
            c.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onResume() {
        super.onResume()
        // 从后台回来续上会话：onPause 已把旧会话停掉；首次进入时 current 还没就位则静默跳过
        playback.resumeSession()
        onPlayerForeground()
    }

    override fun onPause() {
        super.onPause()
        finishLongPress()
        // 离开播放器这一刻停播收尾；onDestroy 之前一定先走 onPause，不重复报
        playback.onStop()
    }

    override fun onStop() {
        super.onStop()
        onPlayerBackgrounded()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        onPipModeChanged(isInPictureInPictureMode)
    }

    override fun onDestroy() {
        finishLongPress()
        cleanupBackgroundPlayback()
        playback.saveProgress(force = true)
        castScanJob?.cancel()
        castConnectJob?.cancel()
        castProxy?.stop()
        castProxy = null
        val casting = castDevice
        castDevice = null
        if (casting != null) {
            saveScope.launch { runCatching { DlnaClient.stop(casting) } }
        }
        playerView?.player = null
        playback.release()
        player = null
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // 锁定态吞掉除音量键外的全部按键：物理 BACK 也不能穿透退出播放器（否则锁屏形同虚设）；
        // BACK 额外给一次「控制已锁定」轻提示 —— 同文本不触发重组，提示在屏期间连按不会刷屏
        if (screenLocked && keyCode != KeyEvent.KEYCODE_VOLUME_UP &&
            keyCode != KeyEvent.KEYCODE_VOLUME_DOWN
        ) {
            if (keyCode == KeyEvent.KEYCODE_BACK) showToast("控制已锁定")
            return true
        }
        val controllerVisible = playerView?.isControllerFullyVisible == true
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                player?.let { if (it.isPlaying) it.pause() else it.play() }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                seekBy(30_000L)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                seekBy(-10_000L)
                return true
            }
            // 控制条隐藏时，遥控器左右键直接快退/快进；显示时交给控制条做焦点移动
            KeyEvent.KEYCODE_DPAD_LEFT -> if (!controllerVisible) { seekBy(-10_000L); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (!controllerVisible) { seekBy(30_000L); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        orientationView?.setImageResource(orientationIcon())
        // 转屏后窗口尺寸 / inset 变化，必须重新应用沉浸式，
        // 否则可能残留旧的 cutout 留边，画面看起来偏了。
        enterImmersive()
    }

    companion object {
        private const val EXTRA_MEDIA_ID = "media_id"
        private const val PREFS_NAME = "player_prefs"
        private const val DEFAULT_SUBTITLE_BG_ALPHA = 0.35f
        private const val DEFAULT_SUBTITLE_TEXT_SIZE = 18f

        fun intent(context: Context, mediaId: Long): Intent =
            Intent(context, PhonePlayerActivity::class.java).putExtra(EXTRA_MEDIA_ID, mediaId)
    }
}

internal const val KEY_SUBTITLE_BG_ALPHA = "subtitle_bg_alpha"
internal const val KEY_SUBTITLE_TEXT_SIZE = "subtitle_text_size"
