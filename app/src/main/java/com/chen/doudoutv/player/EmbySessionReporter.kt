package com.chen.doudoutv.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Emby 播放会话上报：起播报一次、播放中每 60 秒报一次进度、离开时发停播收尾。
 *
 * 服务端的「观看时长 / 已看」统计只认这套会话，所以它必须完整：
 * 起播晚报会丢开头，收尾漏报会留下一条永远在播的记录。
 *
 * 两个 scope 分开传是必须的：
 *  · [scope] 管心跳，跟着页面生命周期走，页面没了就该停；
 *  · [stopScope] 管收尾那一笔 —— 页面销毁时心跳已被取消，但停播报告还得发出去。
 *
 * 状态通过 [probe] 现取，而不是把播放器传进来：播放器会在切集时整体替换，
 * 闭包里抓旧实例就会一直报上一集的进度。
 */
internal class EmbySessionReporter(
    private val scope: CoroutineScope,
    private val stopScope: CoroutineScope,
    private val probe: () -> Snapshot?,
    private val reportStart: suspend (mediaId: Long, positionMs: Long) -> Boolean,
    private val reportProgress: suspend (mediaId: Long, positionMs: Long, paused: Boolean) -> Unit,
    private val reportStopped: suspend (mediaId: Long, positionMs: Long, durationMs: Long) -> Unit,
    private val pollMs: Long = 500L,
    private val heartbeatMs: Long = 60_000L,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {

    /** 播放器当前状态快照；null 表示播放器已经没了 */
    data class Snapshot(
        val itemId: Long,
        val positionMs: Long,
        val durationMs: Long,
        val isPlaying: Boolean,
        val loading: Boolean,
    )

    private var job: Job? = null
    private var sessionItemId = 0L

    fun start(itemId: Long) {
        // 死链重试会带着同一集再进一次：会话还活着就不重建，否则会多出一条重复记录
        if (job?.isActive == true && sessionItemId == itemId) return
        job?.cancel()
        sessionItemId = itemId
        job = scope.launch {
            // 装载完成才报起播：装载期间播放器还挂着上一集，报出去就是串集
            while (true) {
                val s = probe()
                if (s == null || s.itemId != itemId) return@launch
                if (!s.loading) break
                pause(pollMs)
            }
            val first = probe() ?: return@launch
            if (!reportStart(itemId, first.positionMs)) return@launch
            while (isActive) {
                pause(heartbeatMs)
                val cur = probe() ?: break
                if (cur.itemId != itemId) break
                if (cur.loading) continue
                reportProgress(itemId, cur.positionMs, !cur.isPlaying)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        val s = probe() ?: return
        // 装载期间报出去的是上一集的位置；位置还没起来也没有收尾的意义
        if (s.loading || s.positionMs <= 0L) return
        stopScope.launch {
            runCatching { reportStopped(s.itemId, s.positionMs, s.durationMs) }
        }
    }
}