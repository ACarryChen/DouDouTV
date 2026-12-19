package com.chen.doudoutv.ui.player.tv

import android.os.SystemClock
import android.view.KeyEvent
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import com.chen.doudoutv.player.DownloadMeter
import com.chen.doudoutv.player.EpisodeQueue
import com.chen.doudoutv.player.PlayerFactory
import com.fongmi.android.tv.player.engine.PlayerEngine

/** 只在「已按下播放但数据还没到」时给出提示文本，其余情况返回 null */
internal fun TvPlayerActivity.buildBufferHint(p: Player): String? {
    if (p.playbackState != Player.STATE_BUFFERING) return null
    if (!p.playWhenReady) return null
    val speedText = if (downloadBps < 0L) "测速中" else fmtSpeed(downloadBps)
    val bps = videoBitrateBps(p)
    return if (bps > 0) {
        "缓冲中 · 下载 $speedText · 这条流 ${"%.1f".format(bps / 1_000_000.0)} Mbps"
    } else {
        "缓冲中 · 下载 $speedText"
    }
}

/** 下载速率文本：≥1MB/s 显示 MB，否则 KB（按 1024 折算，和文件管理器里的口径一致） */
internal fun fmtSpeed(bytesPerSec: Long): String =
    if (bytesPerSec >= 1024L * 1024L) {
        "%.1f MB/s".format(bytesPerSec / 1048576.0)
    } else {
        "%.0f KB/s".format(bytesPerSec / 1024.0)
    }

/**
 * 每攒满 1 秒刷新一次实测网速，让缓冲提示里的数字一秒一跳。
 *
 * 挂在 500ms 的进度 ticker 上而不是单开一个定时器：ticker 已经在跑，多一个定时器
 * 就多一条要跟着播放器生命周期收的路。窗口长度按实际经过时间折算，不受 ticker 抖动影响。
 *
 * [DownloadMeter] 是进程级单调累计的，这里只取差分；基线在第一次采样时落，所以新播放器
 * 不会把进播放器之前预读留下的字节一次性算成网速。
 */
internal fun TvPlayerActivity.sampleDownloadSpeed() {
    val now = SystemClock.elapsedRealtime()
    val total = DownloadMeter.totalBytes
    if (speedWindowAt == 0L) {
        speedWindowAt = now
        speedWindowBytes = total
        return
    }
    val elapsed = now - speedWindowAt
    if (elapsed < 1_000L) return
    downloadBps = ((total - speedWindowBytes) * 1000L / elapsed).coerceAtLeast(0L)
    speedWindowAt = now
    speedWindowBytes = total
}

/** 当前视频轨的声明码率（bit/s）；容器没写或还拿不到轨信息时返回 0 */
internal fun TvPlayerActivity.videoBitrateBps(p: Player): Int {
    val group = p.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO } ?: return 0
    val index = (0 until group.length).firstOrNull { group.isTrackSelected(it) } ?: 0
    val bitrate = runCatching { group.getTrackFormat(index).bitrate }.getOrNull()
    return if (bitrate != null && bitrate > 0) bitrate else 0
}

// ---------- 轨道 ----------

internal fun TvPlayerActivity.refreshTracks() {
    val p = player ?: return
    val audios = mutableListOf<TvTrack>()
    val texts = mutableListOf<TvTrack>()

    for (group in p.currentTracks.groups) {
        if (group.type != C.TRACK_TYPE_AUDIO && group.type != C.TRACK_TYPE_TEXT) continue
        for (i in 0 until group.length) {
            val format = group.getTrackFormat(i)
            val label = when (group.type) {
                C.TRACK_TYPE_AUDIO -> buildString {
                    append(format.label ?: format.language ?: "声道 ${i + 1}")
                    format.channelCount.takeIf { it > 0 }?.let { append(" · ${it}ch") }
                }
                else -> format.label ?: format.language ?: "字幕 ${i + 1}"
            }
            val track = TvTrack(label, group.type, group, i, group.isTrackSelected(i))
            if (group.type == C.TRACK_TYPE_AUDIO) audios += track else texts += track
        }
    }
    // 「关闭字幕」放在字幕列表第一位，后面依次跟所有字幕轨，
    // 用户可直接在同一行切换：关闭 → 字幕1 → 字幕2 …
    val textTracks = listOf(TvTrack("关闭字幕", C.TRACK_TYPE_TEXT, null, -1, textDisabled)) + texts
    trackOptions = audios + textTracks
}

/** 应用字幕样式（背景透明度 + 字号），与手机端一致 */
internal fun TvPlayerActivity.applySubtitleStyle() {
    val sv = playerView?.subtitleView ?: return
    val bg = android.graphics.Color.argb(
        (subtitleBgAlpha.coerceIn(0f, 1f) * 255f).toInt(), 0, 0, 0
    )
    sv.setStyle(
        // 形参顺序是 (前景, 字底, 窗口底, 描边类型, 描边色, 字体) —— 不是「描边类型排第三」。
        // 排错时窗口底会收到 EDGE_TYPE_NONE(=0) 永远透明，描边类型反而收到背景色。
        androidx.media3.ui.CaptionStyleCompat(
            android.graphics.Color.WHITE,
            bg,
            bg,
            androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_NONE,
            android.graphics.Color.TRANSPARENT,
            null
        )
    )
    sv.setFixedTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, subtitleTextSize)
}

/** FongMi 内核当前解码方式标签（经典内核返回 null 不显示） */
internal fun TvPlayerActivity.decodeLabel(): String? {
    val d = decodeState ?: return null
    return if (d == PlayerEngine.HARD) "硬解" else "软解"
}

/** 当前播放分集在列表里的下标；-1 = 电影、或列表还没加载出来 */
internal fun TvPlayerActivity.currentEpisodeIndex(): Int = EpisodeQueue.indexOf(episodes, current?.id)

/** 上一集：当前集在列表中的前一个 */
internal fun TvPlayerActivity.prevEpisode() {
    val prev = EpisodeQueue.previous(episodes, current?.id)
    if (prev != null) switchEpisode(prev)
    else toast = "已经是第一集"
}

/** 下一集：当前集在列表中的后一个 */
internal fun TvPlayerActivity.nextEpisode() {
    val next = EpisodeQueue.next(episodes, current?.id)
    if (next != null) switchEpisode(next)
    else toast = "已经是最后一集"
}

/** 把选集窗口挪到当前集居中；整表不足一窗时贴左 */
internal fun TvPlayerActivity.centerEpisodeWindow() {
    val idx = currentEpisodeIndex()
    val lastStart = (episodes.size - EPISODE_WINDOW_SIZE).coerceAtLeast(0)
    epWindowStart = if (idx < 0) 0
    else (idx - EPISODE_WINDOW_SIZE / 2).coerceIn(0, lastStart)
}

/**
 * 选集面板翻页，一步一整窗。
 * 两端到底时胶囊留在原地只提示，不把它从组合树里摘掉 —— 焦点正挂在它上面，
 * 节点一消失焦点就不知道去哪了。
 */
internal fun TvPlayerActivity.stepEpisodeWindow(delta: Int) {
    val lastStart = (episodes.size - EPISODE_WINDOW_SIZE).coerceAtLeast(0)
    val next = (epWindowStart + delta * EPISODE_WINDOW_SIZE).coerceIn(0, lastStart)
    if (next == epWindowStart) {
        toast = if (delta < 0) "前面没有更多集了" else "后面没有更多集了"
    }
    epWindowStart = next
}

internal fun TvPlayerActivity.selectTrack(track: TvTrack) {
    val p = player ?: return
    val builder = p.trackSelectionParameters.buildUpon()
    if (track.type == C.TRACK_TYPE_TEXT && track.trackIndex < 0) {
        builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        textDisabled = true
    } else {
        // 关键：从 player.currentTracks 里找当前最新的 group（快照 group 可能已失效）
        val targetMediaGroup = track.group?.mediaTrackGroup ?: return
        val freshGroup = p.currentTracks.groups.firstOrNull { it.mediaTrackGroup === targetMediaGroup }
            ?: return
        builder.setTrackTypeDisabled(track.type, false)
        builder.setOverrideForType(TrackSelectionOverride(freshGroup.mediaTrackGroup, track.trackIndex))
        if (track.type == C.TRACK_TYPE_TEXT) textDisabled = false
    }
    p.trackSelectionParameters = builder.build()
    refreshTracks()
    tick++
}

internal fun TvPlayerActivity.cycleSpeed(value: Float) {
    speed = value
    player?.setPlaybackSpeed(value)
    // 倍速与 tunnel 互斥：非 1x 关直通保住变速，回 1x 再开（治 HDR10 偏灰+掉帧）。
    // fongmi 档 tunnel 归 PlayerManager 自己管，不掺和
    if (!useFongmiKernel) PlayerFactory.setTunnelingEnabled(player, value == 1f)
    toast = "倍速 ${fmtSpeed(value)}"
    tick++
}

// ---------- 按键 ----------

internal fun TvPlayerActivity.seekBy(delta: Long) {
    val p = player ?: return
    val dur = p.duration.takeIf { it > 0L } ?: return
    val target = (p.currentPosition + delta).coerceIn(0L, dur)
    p.seekTo(target)
    seekHint = "${if (delta > 0) "快进" else "快退"} ${fmtTime(target)} / ${fmtTime(dur)}"
    tick++
}

/** 错误类提示走 4 秒：文案长、用户还要按它决定下一步（换线路 / 查网络） */
internal fun TvPlayerActivity.toastError(msg: String) {
    toastLong = true
    toast = msg
}

// ---------- 可聚焦进度条（步进预览 seek） ----------

/** 进度层展开时按 ↑ 进入聚焦态：从当前播放位置开始步进预览 */
internal fun TvPlayerActivity.enterProgressSeek() {
    val p = player ?: return
    progressSeekMode = true
    previewPositionMs = p.currentPosition.coerceIn(0L, p.duration.coerceAtLeast(0L))
    seekHint = "进度条步进 · 左右 ±10 秒 上下 ±60 秒 · OK 确认"
    tick++
}

/** 步进只改预览落点，不真正 seek：位置文本与轨道实时反映预览位置（OK 才落点） */
internal fun TvPlayerActivity.stepProgressSeek(delta: Long) {
    val p = player ?: return
    val dur = p.duration
    if (dur <= 0L) return
    previewPositionMs = (previewPositionMs + delta).coerceIn(0L, dur)
    tick++
}

/** OK 确认：把预览落点真正 seek 过去并退出聚焦态 */
internal fun TvPlayerActivity.confirmProgressSeek() {
    player?.seekTo(previewPositionMs)
    progressSeekMode = false
    seekHint = null
    tick++
}

/** 返回键退出聚焦态：放弃预览落点，进度层保持展开 */
internal fun TvPlayerActivity.exitProgressSeek() {
    progressSeekMode = false
    seekHint = null
    tick++
}

internal fun TvPlayerActivity.togglePlayPause() {
    val p = player ?: return
    if (p.isPlaying) p.pause() else p.play()
    isPlaying = p.isPlaying
    overlayVisible = true
    tick++
}

/**
 * 遥控器按键的唯一入口。
 *
 * 这里用 [dispatchKeyEvent] 而不是 onKeyDown：onKeyDown 只有在整条 View 链都不要这个键时
 * 才会被调用，进度条/工具栏一出现，Compose 的焦点搜索就可能吃掉下键，表现就是
 * 「第一次能呼出、之后要按两次」。dispatchKeyEvent 在最外层，先由我们决定归属。
 *
 * 工具栏打开时方向键 / 确定键交给 Compose 焦点系统（一级按钮行 + 二级选项都在里面），
 * 我们只处理返回键的分层收起。
 */
internal fun TvPlayerActivity.handleTvDispatchKeyEvent(
    event: KeyEvent,
    superDispatch: (KeyEvent) -> Boolean,
): Boolean {
    if (event.action != KeyEvent.ACTION_DOWN) return superDispatch(event)

    if (toolbarOpen) {
        val closed = when (event.keyCode) {
            // 返回键：二级菜单 → 工具栏 → 时间轴，一层一层收，不直接退出播放
            KeyEvent.KEYCODE_BACK ->
                if (panelTab != null) {
                    panelTab = null
                    tick++
                    true
                } else {
                    closeToolbar()
                }
            KeyEvent.KEYCODE_MENU -> closeToolbar()
            else -> false
        }
        if (closed) return true
        // 方向键 / 确定交给 Compose 焦点系统在按钮和选项间移动；
        // 顺手重置自动收起计时，否则用户正横向挑选项，工具栏中途消失。
        tick++
        return superDispatch(event)
    }

    // 可聚焦进度条的聚焦态分支：方向键步进预览、OK 确认落点、返回键退出。
    // 进入后普通态的「左右直接 seek / OK 暂停 / ↓ 呼工具栏」语义全部让位给步进预览；
    // 长按依赖系统按键重复（ACTION_DOWN 连发），步进天然连续且自动加速。
    if (progressSeekMode) {
        return when (event.keyCode) {
            KeyEvent.KEYCODE_BACK -> { exitProgressSeek(); true }
            KeyEvent.KEYCODE_DPAD_LEFT -> { stepProgressSeek(-10_000L); true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { stepProgressSeek(10_000L); true }
            KeyEvent.KEYCODE_DPAD_UP -> { stepProgressSeek(60_000L); true }
            KeyEvent.KEYCODE_DPAD_DOWN -> { stepProgressSeek(-60_000L); true }
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER -> { confirmProgressSeek(); true }
            else -> superDispatch(event)
        }
    }

    return when (event.keyCode) {
        KeyEvent.KEYCODE_BACK ->
            if (overlayVisible) {
                // 时间轴还挂着：先把它收掉，别把用户退出播放
                overlayVisible = false
                overlayDismissedByBack = true
                tick++
                true
            } else {
                superDispatch(event)
            }
        KeyEvent.KEYCODE_DPAD_UP -> {
            // ↑ 直接进入步进预览：不再要求先按 OK 把 overlay 展开。
            // 无论 overlay 是否可见，只要时长有效就进步进态（同时把 overlay 拉起让轨道/位置文本有处可去）。
            // 工具栏开着时 ↑ 不抢它的焦点——工具栏按钮本身有焦点，↑ 是合法的焦点跳转语义。
            if (!toolbarOpen && (player?.duration ?: 0L) > 0L) {
                overlayVisible = true
                enterProgressSeek()
                true
            } else {
                superDispatch(event)
            }
        }
        KeyEvent.KEYCODE_DPAD_DOWN -> {
            // 只呼出工具栏，二级菜单等用户在按钮上按确定再展开
            toolbarOpen = true
            panelTab = null
            overlayVisible = false
            tick++
            true
        }
        KeyEvent.KEYCODE_DPAD_LEFT -> { seekBy(-10_000L); true }
        KeyEvent.KEYCODE_DPAD_RIGHT -> { seekBy(10_000L); true }
        KeyEvent.KEYCODE_DPAD_CENTER,
        KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER -> { togglePlayPause(); true }
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { togglePlayPause(); true }
        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seekBy(30_000L); true }
        KeyEvent.KEYCODE_MEDIA_REWIND -> { seekBy(-10_000L); true }
        else -> superDispatch(event)
    }
}

/** 收起工具栏（返回键 / MENU 键），返回 true 表示事件已消费 */
internal fun TvPlayerActivity.closeToolbar(): Boolean {
    toolbarOpen = false
    panelTab = null
    tick++
    return true
}

