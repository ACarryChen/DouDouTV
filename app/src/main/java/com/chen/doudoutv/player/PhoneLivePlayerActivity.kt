package com.chen.doudoutv.player

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.danmaku.DanmakuConfig
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.chen.doudoutv.R
import com.chen.doudoutv.data.live.LiveRepository
import com.fongmi.android.tv.api.LiveApi
import com.fongmi.android.tv.bean.Channel
import com.fongmi.android.tv.bean.Group
import com.fongmi.android.tv.bean.Live
import com.fongmi.android.tv.Constant
import com.fongmi.android.tv.player.PlayerManager
import com.fongmi.android.tv.player.media.PlaySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 手机端直播播放器 —— 用 Fongmi Kernel 处理 header。
 * 控制条：复用点播的 view_doudou_player + doudou_player_controller，隐藏直播不需要的功能按钮。
 */
@UnstableApi
class PhoneLivePlayerActivity : ComponentActivity() {

    private var manager: PlayerManager? = null
    private var exoPlayer: ExoPlayer? = null
    private var playerView: PlayerView? = null

    private var live: Live? = null
    private var allChannels: List<Pair<Group, Channel>> = emptyList()
    private var currentIndex: Int = 0
    private var sourceNameState by mutableStateOf("")

    private var titleView: TextView? = null
    private var aspectView: TextView? = null
    private var orientationView: android.widget.ImageView? = null
    private var resizeModeState = 0

    companion object {
        const val EXTRA_GROUP = "live.group"
        const val EXTRA_CHANNEL = "live.channel"
        const val EXTRA_SOURCE_URL = "live.source_url"
        const val EXTRA_SOURCE_NAME = "live.source_name"

        fun intent(
            context: Context,
            group: String,
            channel: String,
            sourceUrl: String,
            sourceName: String = ""
        ) = Intent(context, PhoneLivePlayerActivity::class.java).apply {
            putExtra(EXTRA_GROUP, group)
            putExtra(EXTRA_CHANNEL, channel)
            putExtra(EXTRA_SOURCE_URL, sourceUrl)
            putExtra(EXTRA_SOURCE_NAME, sourceName)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val groupName = intent.getStringExtra(EXTRA_GROUP) ?: ""
        val channelName = intent.getStringExtra(EXTRA_CHANNEL) ?: ""
        val sourceUrl = intent.getStringExtra(EXTRA_SOURCE_URL) ?: ""
        val sourceName = intent.getStringExtra(EXTRA_SOURCE_NAME) ?: ""
        sourceNameState = sourceName

        val m = PlayerManager(object : PlayerManager.Callback {
            override fun onPrepare() {}
            override fun onTracksChanged() {}
            override fun onDecodeChanged() {}
            override fun onMediaOptionsChanged() {}
            override fun onError(msg: String) { android.util.Log.e("DodoLive", "onError: $msg") }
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

        setContent {
            PhoneLivePlayerScreen(
                onViewCreated = { view, ctx -> bindPlayerView(view, ctx, sourceUrl, groupName, channelName) },
                updateResizeMode = { view -> updateResizeMode(view) }
            )
        }
    }

    private fun bindPlayerView(view: PlayerView, ctx: Context, sourceUrl: String, groupName: String, channelName: String) {
        playerView = view
        view.player = exoPlayer
        view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        view.useController = true
        view.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
        view.setShutterBackgroundColor(android.graphics.Color.BLACK)
        view.controllerShowTimeoutMs = 6_000
        view.controllerAutoShow = true

        titleView = view.findViewById<TextView>(R.id.doudou_title).also {
            it?.text = if (sourceNameState.isNotBlank()) "$channelName · $sourceNameState" else channelName
        }
        aspectView = view.findViewById<TextView>(R.id.doudou_aspect).also { it?.text = aspectLabel() }

        view.findViewById<View>(R.id.doudou_back).setOnClickListener { finish() }
        listOf(
            R.id.doudou_speed, R.id.doudou_audio, R.id.doudou_subtitle,
            R.id.doudou_episodes, R.id.doudou_intro_skip, R.id.doudou_decode, R.id.doudou_lock
        ).forEach { view.findViewById<View>(it)?.visibility = View.GONE }

        view.findViewById<View>(R.id.doudou_prev_episode).apply {
            setOnClickListener { playPrev() }; visibility = View.VISIBLE
        }
        view.findViewById<View>(R.id.doudou_next_episode).apply {
            setOnClickListener { playNext() }; visibility = View.VISIBLE
        }
        orientationView = view.findViewById<android.widget.ImageView>(R.id.doudou_orientation).apply {
            setImageResource(orientationIcon())
            setOnClickListener { toggleOrientation() }
        }
        aspectView?.setOnClickListener { cycleAspect() }

        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
            orientationView?.visibility = if (visibility == View.VISIBLE) View.VISIBLE else View.GONE
        })

        lifecycleScope.launch {
            runCatching { LiveRepository.parse(sourceUrl) }
                .onSuccess { parsed ->
                    live = parsed
                    val groups = parsed.groups.filter { it.channel.isNotEmpty() }
                    allChannels = groups.flatMap { g -> g.channel.map { c -> g to c } }
                    currentIndex = allChannels.indexOfFirst { (g, c) -> g.name == groupName && c.name == channelName }
                        .coerceAtLeast(0)
                    val (_, ch) = allChannels.getOrNull(currentIndex) ?: return@onSuccess
                    titleView?.text = if (sourceNameState.isNotBlank()) "${ch.name} · $sourceNameState" else ch.name
                    playChannel(ch)
                }
                .onFailure { err ->
                    android.util.Log.e("DodoLive", "phone parse failed", err)
                    playUrl(sourceUrl, emptyMap())
                }
        }
    }

    private suspend fun playChannel(ch: Channel) {
        val (url, headers) = try {
            withContext(Dispatchers.IO) {
                val result = LiveApi.getUrl(ch)
                val real = (result.realUrl?.takeIf { it.isNotBlank() }
                    ?: ch.current
                    ?: result.url?.v()?.takeIf { it.isNotBlank() }
                    ?: ch.current).also {
                    android.util.Log.i("DodoLive", "phone realUrl=[$it] headers=${result.header}")
                }
                real to result.header
            }
        } catch (e: Exception) {
            android.util.Log.e("DodoLive", "phone getUrl failed", e)
            ch.current to emptyMap<String, String>()
        }
        playUrl(url, headers, ch.name)
    }

    private fun playUrl(url: String, headers: Map<String, String> = emptyMap(), title: String = "") {
        android.util.Log.i("DodoLive", "phone play url=[$url]")
        runCatching {
            val spec = PlaySpec.from("phone-live/$title", url, headers, MediaMetadata.Builder().setTitle(title).build()).checkUa()
            manager?.start(spec, Constant.TIMEOUT_PLAY, 0L)
        }.onFailure { e ->
            android.util.Log.e("DodoLive", "phone manager.start failed", e)
        }
    }

    private fun playPrev() {
        if (allChannels.isEmpty()) return
        currentIndex = (currentIndex - 1 + allChannels.size) % allChannels.size
        val (_, ch) = allChannels[currentIndex]
        titleView?.text = if (sourceNameState.isNotBlank()) "${ch.name} · $sourceNameState" else ch.name
        lifecycleScope.launch { playChannel(ch) }
    }

    private fun playNext() {
        if (allChannels.isEmpty()) return
        currentIndex = (currentIndex + 1) % allChannels.size
        val (_, ch) = allChannels[currentIndex]
        titleView?.text = if (sourceNameState.isNotBlank()) "${ch.name} · $sourceNameState" else ch.name
        lifecycleScope.launch { playChannel(ch) }
    }

    private fun cycleAspect() {
        resizeModeState = (resizeModeState + 1) % 3
        updateResizeMode(playerView)
        aspectView?.text = aspectLabel()
    }

    private fun updateResizeMode(view: PlayerView?) {
        view?.setResizeMode(
            when (resizeModeState) {
                1 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                2 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        )
    }

    private fun aspectLabel(): String = when (resizeModeState) { 1 -> "铺满"; 2 -> "缩放"; else -> "适应" }

    private fun orientationIcon(): Int =
        if (resources.configuration.orientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
            R.drawable.doudou_ic_fullscreen_exit else R.drawable.doudou_ic_fullscreen

    private fun toggleOrientation() {
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (isLandscape) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        orientationView?.setImageResource(orientationIcon())
    }

    override fun onDestroy() {
        super.onDestroy()
        manager?.release()
        manager = null
        playerView?.player = null
    }
}

@Composable
@UnstableApi
private fun PhoneLivePlayerScreen(
    onViewCreated: (PlayerView, Context) -> Unit,
    updateResizeMode: (PlayerView) -> Unit
) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx: Context ->
            (LayoutInflater.from(ctx)
                .inflate(R.layout.view_doudou_player, null) as PlayerView).also { view -> onViewCreated(view, ctx) }
        },
        update = { view: PlayerView -> updateResizeMode(view) }
    )
}
