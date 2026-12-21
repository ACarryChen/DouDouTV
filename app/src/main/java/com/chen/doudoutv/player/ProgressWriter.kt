package com.chen.doudoutv.player

import com.chen.doudoutv.data.LibraryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/**
 * 播放进度落盘器：两端播放器共用的一套「什么时候写、写谁」规则。
 *
 * 三条规则都是从 bug 里换来的，别再各写一遍：
 *  1. 装载期间不写。切集时播放器还挂着上一集，此时落盘会把上一集的播放时间写到新一集头上。
 *  2. 非强制写入至少间隔 [minIntervalMs]。ticker 每 500ms 跑一次，逐次写库既费 IO 也没意义。
 *  3. 写入必须挂在独立 scope 上。Activity 销毁时 lifecycleScope 会被取消，最后一笔进度
 *     正好卡在「切到 IO 写库之前」就会丢——所以 scope 由调用方提供，且不能绑生命周期。
 *
 * 写库失败一律吞掉：进度写不进去顶多是续播位置偏一点，不能让播放器崩掉。
 */
internal class ProgressWriter(
    private val scope: CoroutineScope,
    private val write: suspend (itemId: Long, positionMs: Long, durationMs: Long) -> Unit,
    private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val minIntervalMs: Long = 5_000L,
) {

    private val lastWriteAt = AtomicLong(0L)

    /**
     * @param loading 装载中直接跳过（见规则 1）
     * @return 本次是否真的发起了写入，便于排查「为什么进度没动」
     */
    fun save(
        itemId: Long,
        positionMs: Long,
        durationMs: Long,
        force: Boolean,
        loading: Boolean,
    ): Boolean {
        if (loading) return false
        val now = clock()
        if (!force && now - lastWriteAt.get() < minIntervalMs) return false
        lastWriteAt.set(now)
        scope.launch { runCatching { write(itemId, positionMs, durationMs) } }
        return true
    }
}

/** 进度落库的唯一入口：位置必写，时长只在拿到正值时补 */
internal suspend fun LibraryRepository.persistPlaybackProgress(
    itemId: Long,
    positionMs: Long,
    durationMs: Long,
) {
    saveProgress(itemId, positionMs)
    if (durationMs > 0L) fillDuration(itemId, durationMs)
}