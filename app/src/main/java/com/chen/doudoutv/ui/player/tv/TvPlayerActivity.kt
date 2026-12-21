package com.chen.doudoutv.ui.player.tv

import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
import com.chen.doudoutv.AppGraph
import com.chen.doudoutv.data.LibraryRepository
import com.chen.doudoutv.data.PlaybackUrlRepository
import com.chen.doudoutv.data.SourceRepository
import com.chen.doudoutv.core.Prefs
import com.chen.doudoutv.data.format.FormatProbe
import com.chen.doudoutv.data.model.MediaEntity
import com.chen.doudoutv.data.tvbox.TvBoxClient
import com.chen.doudoutv.player.DownloadMeter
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
import com.chen.doudoutv.ui.components.episodeLabel
import com.chen.doudoutv.ui.components.usesSourceEpisodeName
import com.chen.doudoutv.ui.detail.fmtIntroMs
import com.chen.doudoutv.ui.player.IntroOutroPolicy
import com.chen.doudoutv.ui.player.OutroSkipController
import com.chen.doudoutv.ui.player.SkipJumpController
import com.chen.doudoutv.ui.theme.AppColors
import com.chen.doudoutv.ui.theme.DouDouTvTheme
import com.chen.doudoutv.ui.theme.Radius
import com.chen.doudoutv.ui.tv.tvFocusRing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 电视端播放器（与手机端完全独立的一套实现）。
 *
 * 交互遵循遥控器心智，不做触摸手势、不做比例切换：
 *   · OK 键：暂停 / 继续，并显示进度条
 *   · 下方向键：弹出功能工具栏（只有一级按钮，不展开二级菜单）；
 *     在某一个按钮上按确定才展开它的二级选项（倍速 / 字幕 / 音轨 / 字幕样式 / 选集）
 *   · 左右方向键：快退 / 快进 10 秒，带时间提示
 *   · 返回键：按「二级菜单 → 工具栏 → 时间轴」逐层收起，都收起了才退出播放
 *   · 工具栏 10 秒无按键自动收起（进度层仍是 3 秒）
 * 始终全屏，不提供「适应 / 铺满 / 缩放」切换。
 *
 * 按键一律在 [dispatchKeyEvent] 里拦，不用 onKeyDown：
 * onKeyDown 是「View 树没人要」才轮到 Activity 的兜底回调，进度条出现后 Compose 焦点
 * 还在页面上，方向键会被焦点搜索吃掉一次，表现就是「第一次能呼出、之后要按两次」。
 */
@UnstableApi
class TvPlayerActivity : ComponentActivity() {

    internal lateinit var repo: LibraryRepository
    internal lateinit var playbackRepo: PlaybackUrlRepository
    internal lateinit var sourceRepo: SourceRepository
    internal var player: ExoPlayer? = null

    /**
     * FongMi 播放器舱内核（Prefs.playerKernel = fongmi 档）的持有者。
     * PlayerManager 全程一份，切集/换线路直接 start() 换 MediaItem；
     * [player] 在 fongmi 档下指向 manager 的底层 ExoPlayer，全部既有交互
     * （遥控 seek/倍速/轨道/进度保存/Emby 会话）零改动复用。
     */
    internal var manager: PlayerManager? = null

    /** 内核档位在进入本页时定格：设置页改了要重进播放器才生效 */
    internal var useFongmiKernel = false

    internal var mediaId = 0L
    internal val current: MediaEntity? get() = playback.current
    internal var episodes: List<MediaEntity>
        get() = playback.episodes
        set(value) { playback.episodes = value }

    internal val handler = Handler(Looper.getMainLooper())

    // ---------- 供 Compose 读取的界面状态 ----------
    internal var overlayVisible by mutableStateOf(true)

    /**
     * 进度层这一层是不是被返回键收掉的。
     *
     * 收掉之后本轮缓冲不再自动呼出（缓冲结束、或用户自己呼出时复位），否则返回键会一直
     * 在收同一层：收掉 ≤500ms 后 ticker 又打开，而缓冲期 isPlaying=false，3 秒自动隐藏不生效。
     */
    internal var overlayDismissedByBack = false

    /** 功能工具栏（一级按钮行）是否显示 —— 下键唤出，返回键收起 */
    internal var toolbarOpen by mutableStateOf(false)

    /** 工具栏里当前展开的二级菜单；null = 只显示一级按钮，等用户按确定再展开 */
    internal var panelTab by mutableStateOf<TvPanelTab?>(null)

    /**
     * 选集面板的窗口起点。
     * 面板那一行是不滚动的 Row，整表铺进去会把胶囊挤出屏幕（电视上还收不回来），
     * 所以一屏只显示以当前集为中心的一段，两端各挂一颗翻页胶囊。
     */
    internal var epWindowStart by mutableStateOf(0)
    internal var toast by mutableStateOf<String?>(null)

    /**
     * 错误类 toast 标记：错误文案长（还要用户按它决定下一步 —— 换线路 / 查网络），
     * 停留 4 秒；成功/操作回执短文案仍是 1.6 秒。随 toast 一起被 LaunchedEffect 清掉。
     */
    internal var toastLong by mutableStateOf(false)
    internal var seekHint by mutableStateOf<String?>(null)
    internal var isPlaying by mutableStateOf(false)

    /**
     * 可聚焦进度条的聚焦态：进度层展开时按 ↑ 进入。
     * 进入后方向键只步进预览落点（左右 ±10s、上下 ±60s），OK 才真正 seek 过去，
     * 返回键取消；与 ↓ 呼出工具栏的普通态语义互不干扰。
     */
    internal var progressSeekMode by mutableStateOf(false)

    /** 步进预览的落点（毫秒）：进度层的位置文本与轨道实时反映它，不真正 seek */
    internal var previewPositionMs by mutableStateOf(0L)

    /**
     * 缓冲提示（非空 = 正在「想播但没数据」）。
     * 高码率原码资源在低带宽下会长时间不起播，画面看着就是「卡死」；
     * 把此刻的实际下载速率和这条流需要的码率摊出来，用户才能分辨是网速不够还是片子坏了。
     */
    internal var bufferHint by mutableStateOf<String?>(null)
    /** FongMi 内核当前硬解/软解状态：null 表示非 FongMi 内核 */
    internal var decodeState by mutableStateOf<Int?>(null)

    /**
     * 实测下载速率（字节/秒）；-1 = 还没攒满第一个 1 秒窗口。
     *
     * 取「累计已收字节」的 1 秒差分，而不是直接把 Media3 的带宽估算值摆上去：
     * 后者单个样本最长可跨 2 秒、还会跨请求平滑，屏幕上看着像数字半天不动；更麻烦的是我们这条
     * 手工搭的数据源链压根没把 meter 挂成 TransferListener，那个回调一次也不会来，数字永远是 0。
     * 累计值由 [DownloadMeter] 在 OkHttp 真正读字节时提供，差分窗口固定 1 秒，所以这个数字一秒跳一次。
     */
    internal var downloadBps by mutableStateOf(-1L)

    /**
     * 装载中（点击播放 → 首帧出画）。
     *
     * 云盘 / TVBox 线路要先跑 spider 解析出真实地址（实测 2~5 秒），这段时间播放器还停在
     * IDLE，PlayerView 什么都不画，屏幕上就是纯黑 —— 用户会以为点击没生效。
     * 所以从进入播放器第一帧就自己画转圈，而不是等线路解析完、播放器进入 BUFFERING 才有反馈。
     */
    internal var loading by mutableStateOf(true)

    /** 上一个网速窗口的起点（累计字节 + 时刻）；speedWindowAt=0 表示还没建立基线 */
    internal var speedWindowBytes = 0L
    internal var speedWindowAt = 0L
    internal var positionMs by mutableStateOf(0L)
    internal var durationMs by mutableStateOf(0L)
    internal var speed by mutableStateOf(1f)
    internal var titleText by mutableStateOf("")
    internal var trackOptions by mutableStateOf<List<TvTrack>>(emptyList())

    // ---------- 跳过片头 ----------

    /** 剧集壳行手动配置的片头时长（毫秒），0=未配置 */
    internal val introSkipMs: Long get() = playback.introSkipMs

    /** 已配置片头时，点「设片头」弹的确认小面板显隐 */
    internal var showIntroConfirm by mutableStateOf(false)

    // ---------- 跳过片尾 ----------

    /**
     * 剧集片尾绝对位置（毫秒）：用户点击"设置片尾"时的当前播放位置。
     * 播到距此位置剩 5 秒时开始顶部倒计时提示，播到此位置自动切下一集。
     * 0=未配置。按 seriesKey 存 player_prefs（片头走剧集壳行，片尾只在播放器里用，不进库）。
     */
    internal val outroPositionMs: Long get() = playback.outroPositionMs

    /** 「跳过片头|片尾」按钮弹出的两行设置选择框显隐（上设置片头、下设置片尾） */
    internal var showSkipChooser by mutableStateOf(false)

    /** 已配置片尾时的确认小面板显隐（重置 / 清除 / 取消） */
    internal var showOutroConfirm by mutableStateOf(false)

    /** PlayerView 引用：用于设置字幕样式 */
    internal var playerView: PlayerView? = null

    /** 装载中进度圈：平台 ProgressBar，与 PlayerView 自带的缓冲转圈同款 */
    internal var loadingView: ProgressBar? = null

    /**
     * 装载遮罩：一条黑幕，盖在 PlayerView 之上、进度圈之下。
     *
     * 存在的理由只有一个 —— 切集后到新一集首帧上屏之间要花十几秒（解析直链 + 首帧缓冲），
     * 这段时间里 SurfaceView 仍然挂着**上一集的最后一帧**，屏幕上是「第 5 集的标题 + 第 4 集的画面」，
     * 看着就像卡死。`Player.stop()` 在不同电视上并不保证清掉最后一帧，所以由我们自己盖。
     */
    internal var shutterView: View? = null

    /** 字幕是否处于关闭态。自己记录而不是反查播放器，避免不同 Media3 小版本 API 差异 */
    internal var textDisabled by mutableStateOf(false)

    /** 字幕样式：背景透明度 / 字号，与手机端共用同一份偏好文件（player_prefs） */
    internal var subtitleBgAlpha by mutableStateOf(DEFAULT_SUBTITLE_BG_ALPHA)
    internal var subtitleTextSize by mutableStateOf(DEFAULT_SUBTITLE_TEXT_SIZE)

    internal var prefs: android.content.SharedPreferences? = null

    internal val engine: PlaybackEngine by lazy {
        if (useFongmiKernel) TvFongmiEngine() else TvClassicEngine()
    }

    internal val playback: PlaybackController by lazy {
        PlaybackController(
            scope = workScope,
            resolver = PlayUrlResolver { item, forceRefresh ->
                playbackRepo.resolveTvBoxPlayUrl(item, forceRefresh)
            },
            engine = engine,
            callbacks = object : PlaybackController.Callbacks {
                override fun onLoadingChanged(loading: Boolean) {
                    this@TvPlayerActivity.loading = loading
                    if (loading) {
                        positionMs = 0L
                        durationMs = 0L
                        isPlaying = false
                        bufferHint = null
                    }
                }

                override fun onCurrentChanged(item: MediaEntity, episodeSwitch: Boolean) {
                    titleText = displayTitle(item)
                    if (episodeSwitch) {
                        overlayVisible = true
                        panelTab = null
                        centerEpisodeWindow()
                        tick++
                    }
                }

                override fun onToast(text: String, isError: Boolean) {
                    if (isError) toastError(text) else toast = text
                }

                override fun onIntroSkipped(jumpMs: Long) {
                    positionMs = jumpMs
                    toast = "已跳过片头"
                }

                override fun onOutroCountdown(seconds: Long) {
                    toast = "即将跳过片尾 ${seconds}秒"
                }

                override fun onOutroClearCountdown() {
                    if (toast?.startsWith("即将跳过片尾") == true) toast = null
                }

                override fun onPlaybackFinished() {
                    toast = "本剧已播完"
                }
            },
            progressWriter = progressWriter,
            skipEnabled = { Prefs.skipIntroEnabled },
            speed = { speed },
            loadIntroMs = { key ->
                runCatching { repo.shellOf(key)?.introSkipMs ?: 0L }.getOrDefault(0L)
            },
            loadOutroMs = { key -> prefs?.getLong(IntroOutroPolicy.outroKey(key), 0L) ?: 0L },
            saveIntroMs = { key, ms ->
                runCatching { repo.setIntroSkip(key, ms) }.getOrDefault(false)
            },
            saveOutroMs = { key, ms ->
                prefs?.edit()?.putLong(IntroOutroPolicy.outroKey(key), ms)?.apply()
            },
            embyStart = { id -> if (::embyReporter.isInitialized) embyReporter.start(id) },
            embyStop = { if (::embyReporter.isInitialized) embyReporter.stop() },
            prefetchUrl = { ep ->
                withContext(Dispatchers.IO) { playbackRepo.resolveTvBoxPlayUrl(ep) }
            },
            prefetchAdjacent = true,
        )
    }

    /**
     * 装载 / 预热用的 scope，onDestroy 一并取消。
     * 原来每处各自 `CoroutineScope(...)`：退出播放后 spider 解析还在跑，
     * 完回来会对已 release 的播放器调方法、给已 detach 的 PlayerView 挂上新 ExoPlayer，
     * 那一路的解码器没人 release。
     * 落进度不在这里挂：见 [saveProgress]，它要能在 Activity 已经销毁后把最后一笔写完。
     */
    internal val workScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    internal val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 进度落盘规则见 [ProgressWriter]：装载中不写、5 秒节流、强制写绕过节流 */
    internal val progressWriter = ProgressWriter(
        scope = saveScope,
        write = { id, pos, dur -> repo.persistPlaybackProgress(id, pos, dur) },
    )

    /** 交互计数：每次按键 / 选项切换都 +1，用于重置 3 秒自动隐藏 */
    internal var tick by mutableStateOf(0)

    internal val progressTicker = object : Runnable {
        override fun run() {
            player?.let { p ->
                // 网速和缓冲提示不受 loading 影响：装载那一程（解析完 → 首帧）恰恰是最需要看到
                // 「到底在下多少」的时候，把它一起挂进下面的门里等于加载全程只显示测速中。
                sampleDownloadSpeed()
                bufferHint = buildBufferHint(p)
                // 装载期间（进播放器 / 切集）暂停下面的写入：这时播放器还挂着上一集，
                // 继续跑就会把上一集的进度、时长写到新一集头上。
                if (!loading) {
                    positionMs = p.currentPosition.coerceAtLeast(0L)
                    durationMs = p.duration.takeIf { it > 0L } ?: 0L
                    isPlaying = p.isPlaying
                    // 缓冲时把进度层叫回来：不然后台在缓冲、屏幕上什么都看不到。工具栏开着时不抢它的位子。
                    // 但用户用返回键收掉过一次，本轮缓冲就不再叫（见 overlayDismissedByBack）——
                    // 收掉之后 ≤500ms 又自动打开、而缓冲期 isPlaying=false 那条 3 秒自动隐藏又不成立，
                    // 返回键就永远在收同一层，表现是「要连按两下才退出播放」。
                    if (bufferHint == null) {
                        overlayDismissedByBack = false
                    } else if (!overlayDismissedByBack && !toolbarOpen) {
                        overlayVisible = true
                    }
                    if (p.isPlaying) playback.saveProgress(force = false)
                    // 片头跳过 / 片尾倒计时 / 预热统一由共享控制器驱动
                    playback.onTick()
                }
            }
            handler.postDelayed(this, 500L)
        }
    }

    /**
     * 创建电视端播放器，同时把网速窗口清空。
     *
     * 两处创建点（首次进入 / 换云盘源重建）都要走这里：[DownloadMeter] 是进程级累计的，
     * 不重建基线的话第一秒会把上一段没读完的字节一起算进来，跳出一个离谱数字。
     */
    internal fun newTvPlayer(headers: Map<String, String>): ExoPlayer =
        PlayerFactory.createTvPlayer(this, headers).also { p ->
            downloadBps = -1L
            speedWindowAt = 0L
            speedWindowBytes = 0L
            p.addListener(classicTvListener(p))
        }

    // ---------- PlaybackEngine 适配 ----------

    internal inner class TvClassicEngine : PlaybackEngine {
        internal var currentHeaders: Map<String, String> = emptyMap()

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
                PlayerFactory.release(player)
                player = null
                val np = newTvPlayer(headers)
                player = np
                playerView?.player = np
            }
            val p = player ?: return false
            p.setMediaItem(MediaItem.fromUri(url))
            p.prepare()
            if (startPositionMs > 3_000L) p.seekTo(startPositionMs)
            p.setPlaybackSpeed(speed)
            // 智能 tunnel 是 classic 路径的调优（HDR10 偏灰+掉帧修复）；fongmi 档用它自己的 DecodeSetting
            PlayerFactory.setTunnelingEnabled(p, speed == 1f)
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

    internal inner class TvFongmiEngine : PlaybackEngine {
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
            startWithTvFongmiKernel(item, url, headers, startPositionMs, speed)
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

    internal fun classicTvListener(p: ExoPlayer): Player.Listener = object : Player.Listener {
        // 首帧真正上屏才算「加载好了」：READY 只代表数据够播，电视上从 READY 到
        // 出画还有几百毫秒，提前撤掉转圈会看到一段黑屏闪烁。
        override fun onRenderedFirstFrame() {
            if (player === p) playback.markLoaded()
        }

        override fun onTracksChanged(tracks: Tracks) {
            // 轨道是解析首帧之后才齐的（进来时播放器还 IDLE / BUFFERING），
            // 不在这里刷一次，字幕/音轨二级菜单就只剩「关闭字幕」一项。
            refreshTracks()
            val info = FormatProbe.fromTracks(tracks) ?: return
            val item = current ?: return
            lifecycleScope0 { repo.savePlaybackFormat(item, info) }
        }

        override fun onPlaybackStateChanged(state: Int) {
            // 换源重建播放器时，旧实例的回调可能还排在主线程队列里。
            // 不认实例，旧播放器的 READY / ENDED 会盖到正在加载的新集上。
            if (player !== p) return
            if (state == Player.STATE_READY) playback.onPlayerReady()
            if (state == Player.STATE_ENDED) playback.onPlaybackEnded()
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            if (player !== p) return
            playback.onPlayerError(error.errorCodeName, error.cause?.message)
        }
    }

    // ---------- FongMi 内核桥 ----------

    /** fongmi 档的播放器换绑：PlayerManager 重建底层实例时也要跟着换绑并重挂监听 */
    internal fun bindKernelPlayer(p: ExoPlayer) {
        p.removeListener(kernelPlayerListener)
        p.addListener(kernelPlayerListener)
        player = p
        playerView?.player = p
    }

    /**
     * PlayerManager 自带装载超时与错误恢复（decode/IO 自动重试），这里只挂它
     * 不覆盖的三件事：首帧撤黑幕、READY 兜底撤圈、播完连播。
     */
    internal val kernelPlayerListener = object : Player.Listener {
        override fun onRenderedFirstFrame() {
            playback.markLoaded()
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_READY) playback.onPlayerReady()
            if (state == Player.STATE_ENDED) playback.onPlaybackEnded()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enterImmersive()

        val graph = AppGraph.of(applicationContext)
        repo = graph.library
        playbackRepo = graph.playback
        sourceRepo = graph.sources
        embyReporter = EmbySessionReporter(
            scope = workScope,
            stopScope = saveScope,
            probe = ::embySnapshot,
            reportStart = { id, pos -> repo.reportPlaybackStartToEmby(id, pos) },
            reportProgress = { id, pos, paused -> repo.reportPlaybackProgressToEmby(id, pos, paused) },
            reportStopped = { id, pos, dur -> repo.reportPlaybackStoppedToEmby(id, pos, dur) },
        )
        mediaId = intent.getLongExtra(EXTRA_MEDIA_ID, 0L)
        // 内核档位进入本页时定格：设置页改了要重进播放器才生效
        useFongmiKernel = Prefs.playerKernel == Prefs.KERNEL_FONGMI

        // 字幕样式在 PlayerView 建出来时（AndroidView factory 里的 applySubtitleStyle）生效，
        // 所以要在 setContent 之前把上次的选择读回来
        val sp = getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
        prefs = sp
        subtitleBgAlpha = sp.getFloat(KEY_SUBTITLE_BG_ALPHA, DEFAULT_SUBTITLE_BG_ALPHA)
        subtitleTextSize = sp.getFloat(KEY_SUBTITLE_TEXT_SIZE, DEFAULT_SUBTITLE_TEXT_SIZE)

        // 播放器恒暗：TV 端浏览界面现在跟随颜色模式（Main onResume 会写 false），
        // 播放器界面自己压回暗档，返回时由 Main 的 onResume 写回浏览档
        AppColors.darkUi = true

        setContent {
            DouDouTvTheme {
                TvPlayerScreen()
            }
        }

        loadInitial()
    }

    // ---------- 装载 ----------

    internal fun loadInitial() {
        lifecycleScope0 {
            val item = runCatching { repo.getMedia(mediaId) }.getOrNull()
            if (item == null) {
                loading = false
                toastError("找不到该媒体")
                return@lifecycleScope0
            }
            // 查 source token 构造 Emby header —— 第二个 Emby 源严格鉴权需要 X-Emby-Authorization
            val headers = buildMap {
                val source = runCatching { sourceRepo.getSource(item.sourceId) }.getOrNull()
                if (source?.token?.isNotBlank() == true) {
                    put("X-Emby-Authorization", "MediaBrowser Token=\"${source.token}\"")
                }
            }
            playback.startInitial(item, headers)
            // 轨道不在这里刷：刚 setMediaItem 的播放器还没有 currentTracks，
            // 刷了也是空列表；真正的刷新由 onTracksChanged 回调负责
            val list = runCatching { repo.episodes(item.seriesKey) }.getOrDefault(emptyList())
            // 上下集只在同一个网盘 / 同一条线路里走：episodes(seriesKey) 是全量，
            // 多线路的剧直接按它取下一集会跳到别的网盘（别的网盘还常常解析失败）。
            // playSource 为空的源（Emby、单线路 TVBox）没有线路概念，仍按全量。
            val source = item.playSource
            episodes = list.filter {
                it.seriesKey == item.seriesKey && (source.isBlank() || it.playSource == source)
            }
                // 与手机端同一口径：没有地址的分集不进上下集列表，否则「下一集」会跳到空条目
                .filter { it.uri.isNotBlank() }
                .sortedWith(compareBy({ it.season }, { it.episode }))
            refreshTracks()
        }
    }

    /** 「设片头」点击：未配置 → 写当前播放位置（>10 分钟拒绝）；已配置 → 弹确认小面板 */
    internal fun onIntroClick() {
        val cur = current ?: return
        if (cur.kind != com.chen.doudoutv.data.model.MediaKind.EPISODE || cur.seriesKey.isBlank()) return
        val pos = positionMs
        if (introSkipMs > 0L) {
            showIntroConfirm = true
            return
        }
        IntroOutroPolicy.introPositionIssue(pos)?.let { issue ->
            val msg = IntroOutroPolicy.introPositionMessage(issue)
            if (issue == IntroOutroPolicy.IntroPositionIssue.TooLate) toastError(msg) else toast = msg
            return
        }
        saveIntroSkip(cur.seriesKey, pos)
    }

    /** 写片头时长到剧集壳行（0=清除），成功后 toast 反馈 */
    internal fun saveIntroSkip(seriesKey: String, ms: Long) {
        playback.saveIntroSkip(seriesKey, ms)
    }

    /** 「跳过片头|片尾」按钮：弹两行设置选择框（上面设置片头、下面设置片尾） */
    internal fun onSkipClick() {
        val cur = current ?: return
        if (cur.kind != com.chen.doudoutv.data.model.MediaKind.EPISODE || cur.seriesKey.isBlank()) return
        showSkipChooser = true
    }

    /**
     * 设置片尾：存当前播放位置为片尾绝对时间点。
     * · 未配置 → 直接存当前位置；
     * · 已配置 → 弹确认小面板（改为当前位置 / 清除 / 取消）。
     */
    internal fun onOutroOption() {
        val cur = current ?: return
        if (cur.kind != com.chen.doudoutv.data.model.MediaKind.EPISODE || cur.seriesKey.isBlank()) return
        if (outroPositionMs > 0L) {
            showOutroConfirm = true
            return
        }
        saveOutroPosition(cur.seriesKey, positionMs)
    }

    /** 写片尾绝对时间点到 player_prefs（0=清除），同步落盘后刷新按钮文案 */
    internal fun saveOutroPosition(seriesKey: String, posMs: Long) {
        playback.saveOutroPosition(seriesKey, posMs)
    }

    /** 切集：先落上一集进度、停会话、暂停播放器，再解析新一集 */
    internal fun switchEpisode(ep: MediaEntity) {
        playback.switchEpisode(ep)
    }

    // ---------- 进度保存 ----------

    /** 用独立 scope 保存进度，Activity 销毁后的最后一笔也能写完 */
    internal fun saveProgress(force: Boolean) {
        playback.saveProgress(force)
    }

    /**
     * Emby 播放会话：起播报一次，播放中每 60 秒报一次进度，离开时停播收尾。
     * 服务端的观看时长统计只认这套会话上报；非 Emby 条目起播返回 false，循环直接退出。
     */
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

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        handleTvDispatchKeyEvent(event) { super.dispatchKeyEvent(it) }

    override fun onResume() {
        super.onResume()
        // 从后台回来续上会话：onPause 已把旧会话停掉；首次进入时 current 还没就位则静默跳过
        playback.resumeSession()
    }

    override fun onPause() {
        super.onPause()
        // 离开播放器这一刻停播收尾；onDestroy 之前一定先走 onPause，不重复报
        playback.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacks(progressTicker)
        // 先停掉在飞的装载/预热，再 release 播放器：反过来的话，
        // 解析回来那一步还会摸到已释放的实例和已 detach 的 PlayerView
        workScope.cancel()
        playerView?.player = null
        playback.release()
        player = null
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersive()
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

    // 避免与 lifecycle-runtime-ktx 的 lifecycleScope 扩展名混淆，这里包一层
    internal fun lifecycleScope0(block: suspend () -> Unit) {
        workScope.launch { block() }
    }

    companion object {
        internal const val EXTRA_MEDIA_ID = "media_id"
        internal const val PREFS_NAME = "player_prefs"
        internal const val DEFAULT_SUBTITLE_BG_ALPHA = 0.0f
        internal const val DEFAULT_SUBTITLE_TEXT_SIZE = 22f


        fun intent(context: android.content.Context, mediaId: Long) =
            android.content.Intent(context, TvPlayerActivity::class.java)
                .putExtra(EXTRA_MEDIA_ID, mediaId)

        internal val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    }
}
