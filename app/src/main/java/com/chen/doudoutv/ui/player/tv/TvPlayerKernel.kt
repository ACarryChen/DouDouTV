package com.chen.doudoutv.ui.player.tv

import android.net.Uri
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.danmaku.DanmakuConfig
import com.chen.doudoutv.data.format.FormatProbe
import com.chen.doudoutv.data.model.MediaEntity
import com.fongmi.android.tv.player.PlayerManager
import com.fongmi.android.tv.player.media.PlaySpec

/** VOD 起播等待上限：电视盒子上云盘直链/慢 CDN 首次响应更慢 */
private const val FONGMI_VOD_START_TIMEOUT_MS = 60_000L

@UnstableApi
/**
 * FongMi 内核起播（fongmi 档）。
 *
 * 纯 FongMi 栈：数据源/extractor/缓冲/错误恢复全用它的默认链
 * （OkHttp.player + DefaultExtractorsFactory + DecodeSetting tunnel），
 * 电视端 classic 的磁盘缓存、防和谐归一化、字节计量、智能 tunnel 调优不在环上——
 * 这一档是 HDR/兼容性对照观测期，翻车可设置页切回 classic。
 */
internal fun TvPlayerActivity.startWithTvFongmiKernel(
    item: MediaEntity,
    url: String,
    headers: Map<String, String>,
    startPosition: Long,
    speed: Float
) {
    val m = obtainTvManager()
    val spec = PlaySpec.from(
        playKey(item), url, headers,
        MediaMetadata.Builder().setTitle(displayTitle(item)).build()
    ).checkUa()
    // 网盘直链不带 .iso 后缀，media3 靠「URL 后缀或 MIME=video/iso」二选一识别蓝光 ISO；
    // 不标的话会掉进普通 extractor 管线报 UnrecognizedInputFormatException。
    val looksIso = item.title.contains(".iso", ignoreCase = true) || url.contains(".iso", ignoreCase = true)
    if (looksIso) spec.setFormat(MimeTypes.VIDEO_ISO)
    m.start(spec, FONGMI_VOD_START_TIMEOUT_MS, if (startPosition > 3_000L) startPosition else 0L)
    m.setSpeed(speed)
}

/** FongMi 内核的轨道记忆键：集级稳定，跨会话可复用 */
internal fun TvPlayerActivity.playKey(item: MediaEntity): String = "tv/${item.sourceId}/${item.id}"

internal fun TvPlayerActivity.obtainTvManager(): PlayerManager {
    manager?.let { return it }
    val m = PlayerManager(TvFongMiCallback(this))
    manager = m
    bindKernelPlayer(m.player as ExoPlayer)
    decodeState = m.decode
    return m
}

/**
 * PlayerManager.Callback 桥：把内核事件映射到本页既有状态。
 * 弹幕四个回调给空体——没有弹幕源，二期再接。
 */
private class TvFongMiCallback(private val activity: TvPlayerActivity) : PlayerManager.Callback {
    override fun onPrepare() {
    }

    override fun onTracksChanged() {
        activity.refreshTracks()
        val info = activity.player?.currentTracks?.let { FormatProbe.fromTracks(it) } ?: return
        val item = activity.current ?: return
        activity.lifecycleScope0 { activity.repo.savePlaybackFormat(item, info) }
    }

    override fun onDecodeChanged() {
        activity.decodeState = activity.manager?.decode
    }

    override fun onMediaOptionsChanged() {
    }

    override fun onError(msg: String) {
        activity.playback.onEngineError(msg)
    }

    override fun onPlayerRebuild(newPlayer: Player) {
        activity.bindKernelPlayer(newPlayer as ExoPlayer)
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

