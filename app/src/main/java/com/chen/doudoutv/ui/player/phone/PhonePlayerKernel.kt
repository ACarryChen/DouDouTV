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
import com.fongmi.android.tv.player.PlayerManager
import com.fongmi.android.tv.player.engine.PlayerEngine
import com.fongmi.android.tv.player.media.PlaySpec
import com.chen.doudoutv.ui.components.AppButton
import com.chen.doudoutv.ui.components.AppButtonVariant
import com.chen.doudoutv.player.DownloadMeter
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


private class PhoneFongMiCallback(private val activity: PhonePlayerActivity) : PlayerManager.Callback {
    override fun onPrepare() {
    }

    override fun onTracksChanged() {
        activity.player?.currentTracks?.let { activity.rememberFormat(it) }
    }

    override fun onDecodeChanged() {
        activity.updateDecodeLabel(activity.manager)
    }

    override fun onMediaOptionsChanged() {
    }

    override fun onError(msg: String) {
        activity.playback.onEngineError(msg)
    }

    override fun onPlayerRebuild(newPlayer: Player) {
        activity.playerView?.player = newPlayer
    }

    // Java 侧无 @NonNull：没接弹幕时 uri 传 null（notifyDanmakuSourceChanged ← setMediaItem），
    // 参数必须可空，否则 Kotlin 非空检查直接 NPE 闪退
    override fun onDanmakuSourceChanged(uri: Uri?) {
    }

    override fun onDanmakuConfigChanged(config: DanmakuConfig?) {
    }

    override fun onDanmakuEnabledChanged(enabled: Boolean) {
    }

    override fun onDanmakuSent(text: String?) {
    }
}

internal fun PhonePlayerActivity.classicListener(p: ExoPlayer): Player.Listener = object : Player.Listener {
    override fun onPlaybackStateChanged(state: Int) {
        // 换源重建播放器时，旧实例的回调可能还排在主线程队列里。
        // 不认实例，旧播放器的 READY / ENDED 会盖到正在加载的新集上。
        if (player !== p) return
        if (state == Player.STATE_ENDED) playback.onPlaybackEnded()
        if (state == Player.STATE_READY) playback.onPlayerReady()
        watchBuffering()
    }

    // 首帧真正上屏才撤黑幕：READY 只代表数据够播，从 READY 到出画还有几百毫秒
    override fun onRenderedFirstFrame() {
        if (player === p) playback.markLoaded()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        updatePlayPauseLabel()
    }

    override fun onTracksChanged(tracks: Tracks) {
        rememberFormat(tracks)
    }

    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
        if (player !== p) return
        playback.onPlayerError(error.errorCodeName, error.cause?.message)
    }
}

/**
 * 播放期读真实轨道（分辨率/HDR/杜比视界/音轨），回写画质到剧集壳。
 * 详情页那条文件名推测值可能不准，以这里读到的码流信息为准；仓储侧判重，不会重复写。
 */
internal fun PhonePlayerActivity.rememberFormat(tracks: Tracks) {
    val info = FormatProbe.fromTracks(tracks) ?: return
    val item = current ?: return
    lifecycleScope.launch {
        saveRepo.savePlaybackFormat(item, info)
    }
}


/** VOD 起播等待上限：云盘直链/慢 CDN 首次响应常超过 15 秒 */
private const val FONGMI_VOD_START_TIMEOUT_MS = 45_000L

// ---------- FongMi 内核桥 ----------

/**
 * FongMi 内核起播（fongmi 档）。
 *
 * ①b 纯 FongMi 栈：数据源/extractor/缓冲/错误恢复全用它的默认链
 * （OkHttp.player + 只读 SimpleCache + DefaultExtractorsFactory + 15s 起播超时），
 * 我们的磁盘缓存、防和谐归一化、字节计量、LoadControl 调优都不在环上——
 * 这一档是效果对照观测期，翻车可设置页切回 classic。
 */
internal fun PhonePlayerActivity.startWithFongmiKernel(item: MediaEntity, url: String, headers: Map<String, String>, startPosition: Long, speed: Float) {
    val m = obtainManager()
    val spec = PlaySpec.from(playKey(item), url, headers, MediaMetadata.Builder().setTitle(displayTitle(item)).build()).checkUa()
    // 网盘直链不带 .iso 后缀，media3 靠「URL 后缀或 MIME=video/iso」二选一识别蓝光 ISO；
    // 不标的话会掉进普通 extractor 管线报 UnrecognizedInputFormatException。
    // 文件名可能藏在分集名（网盘分集 title=文件名）或直链 query（filename=xxx.iso）里
    val looksIso = item.title.contains(".iso", ignoreCase = true) || url.contains(".iso", ignoreCase = true)
    if (looksIso) spec.setFormat(MimeTypes.VIDEO_ISO)
    m.start(spec, FONGMI_VOD_START_TIMEOUT_MS, if (startPosition > 3_000L) startPosition else 0L)
    m.setSpeed(speed)
}

/** FongMi 内核的轨道记忆键：集级稳定，跨会话可复用 */
internal fun PhonePlayerActivity.playKey(item: MediaEntity): String = "phone/${item.sourceId}/${item.id}"

internal fun PhonePlayerActivity.obtainManager(): PlayerManager {
    manager?.let { return it }
    val m = PlayerManager(PhoneFongMiCallback(this))
    manager = m
    val p = m.player
    player = p as ExoPlayer
    playerView?.player = p
    playerView?.controllerAutoShow = false
    // 显示解码方式标签（FongMi 内核专属）
    decodeView?.visibility = View.VISIBLE
    updateDecodeLabel(m)
    // PlayerManager 自带装载超时与错误恢复（decode/IO 自动重试），这里只挂它
    // 不覆盖的三件事：播完连播、首帧撤黑幕、播放按钮状态
    p.addListener(object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            if (player !== p) return
            if (state == Player.STATE_ENDED) playback.onPlaybackEnded()
            if (state == Player.STATE_READY) playback.onPlayerReady()
            watchBuffering()
        }

        override fun onRenderedFirstFrame() {
            if (player === p) playback.markLoaded()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            updatePlayPauseLabel()
        }
    })
    return m
}


