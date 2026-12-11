package com.chen.doudoutv.player

import android.net.Uri
import android.util.Log
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.danmaku.DanmakuConfig
import com.fongmi.android.tv.Constant
import com.fongmi.android.tv.api.LiveApi
import com.fongmi.android.tv.bean.Channel
import com.fongmi.android.tv.player.PlayerManager
import com.fongmi.android.tv.player.media.PlaySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 直播页内嵌播放会话。
 *
 * TV 小窗 / TV 全屏、手机竖屏 / 横屏共用同一个实例：
 * 切换容器只改变 PlayerView 的布局，不释放播放器、不重新拉流。
 *
 * 内部统一走 FongMi [PlayerManager.start]，由内核处理直播源请求头、UA 与解析，
 * 不直接对 ExoPlayer 设置 MediaItem。
 */
@UnstableApi
class LivePlayerSession(
    private val scope: CoroutineScope,
    private val onPlayError: (String) -> Unit = {}
) {
    private var manager: PlayerManager? = null

    /** 切台解析任务；快速换台时取消上一次，避免旧地址后返回覆盖新台 */
    private var prepareJob: Job? = null

    /** 自增令牌：即使旧任务无法取消，也只允许最后一次请求起播 */
    private var playToken = 0L

    var player: ExoPlayer? = null
        private set

    /** 由 UI 层注册，用于缓冲 / 起播状态刷新 */
    var listener: Player.Listener? = null
        private set

    fun attach(
        onState: (buffering: Boolean, playing: Boolean) -> Unit
    ): ExoPlayer {
        val m = PlayerManager(object : PlayerManager.Callback {
            override fun onPrepare() {}
            override fun onTracksChanged() {}
            override fun onDecodeChanged() {}
            override fun onMediaOptionsChanged() {}
            override fun onError(msg: String) {
                onPlayError(msg)
            }
            override fun onPlayerRebuild(newPlayer: Player) {}
            override fun onDanmakuSourceChanged(uri: Uri?) {}
            override fun onDanmakuConfigChanged(config: DanmakuConfig?) {}
            override fun onDanmakuEnabledChanged(enabled: Boolean) {}
            override fun onDanmakuSent(text: String?) {}
        })
        val p = m.player as ExoPlayer
        manager = m
        player = p
        p.playWhenReady = true

        val l = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                onState(state == Player.STATE_BUFFERING, p.isPlaying)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                onState(p.playbackState == Player.STATE_BUFFERING, isPlaying)
            }
        }
        listener = l
        p.addListener(l)
        return p
    }

    /**
     * 解析频道真实地址并起播。
     *
     * 两层超时保护：
     *   1. LiveApi.getUrl 内部 Source.fetch 走 FongMi OkHttp.client(30s)，如果频道 URL
     *      带 parse 参数（PHP 动态源）会真的发 HTTP 请求——这里 withTimeoutOrNull(5s)
     *      提前兜底，超时就跳过解析直接用 channel.current 直链
     *   2. m.start 的 TIMEOUT_PLAY=15s 保护 ExoPlayer 起播准备（setMediaItem→STATE_READY），
     *      不保护 URL 解析本身。如果 URL 解析卡了 30s，PlayerManager 超时计时根本还没开始。
     */
    fun play(channel: Channel) {
        val m = manager ?: return
        val token = ++playToken
        Log.i("LiveDebug", "[${System.currentTimeMillis()}] play() called ch=${channel.name} url=${channel.current}")
        prepareJob?.cancel()
        prepareJob = scope.launch {
            // URL 解析层：5s 超时。
            // 普通 IPTV http/https URL 不匹配任何 FongMi Extractor，Source.fetch 直接返回原 URL，
            // 微秒级。但 PHP 动态源 / spider liveContent 产物会真发 HTTP 请求，走 OkHttp.client(30s)。
            val (url, headers) = try {
                kotlinx.coroutines.withTimeoutOrNull(5_000L) {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            val result = LiveApi.getUrl(channel)
                            val real = result.realUrl?.takeIf { it.isNotBlank() }
                                ?: channel.current.orEmpty()
                            real to result.header
                        }.getOrElse { channel.current.orEmpty() to emptyMap() }
                    }
                } ?: (channel.current.orEmpty() to emptyMap())
            } catch (e: Exception) {
                channel.current.orEmpty() to emptyMap()
            }
            if (token != playToken) return@launch
            if (url.isBlank()) {
                onPlayError("未解析到可播放地址")
                return@launch
            }
            Log.i("LiveDebug", "[${System.currentTimeMillis()}] url resolved → ${url.take(120)}")
            val spec = PlaySpec.from(
                "live/${channel.name}",
                url,
                headers,
                MediaMetadata.Builder().setTitle(channel.name).build()
            ).checkUa()
            Log.i("LiveDebug", "[${System.currentTimeMillis()}] m.start() called TIMEOUT_PLAY=${Constant.TIMEOUT_PLAY}")
            m.start(spec, Constant.TIMEOUT_PLAY, 0L)
        }
    }

    fun setPlaying(play: Boolean) {
        val p = player ?: return
        if (play) p.play() else p.pause()
    }

    fun release() {
        prepareJob?.cancel()
        prepareJob = null
        listener?.let { player?.removeListener(it) }
        listener = null
        manager?.release()
        manager = null
        player = null
    }
}
