package com.chen.doudoutv.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Emby 会话上报的三段：起播、心跳、收尾。
 *
 * 这套上报决定服务端的「观看时长 / 已看」，以前两端各写一份，只能靠真机看 Emby 后台验证。
 * 现在用脚本化的播放器状态把时序钉住：装载中等、切集停、位置为 0 不发。
 */
class EmbySessionReporterTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val stopScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    private val started = mutableListOf<Pair<Long, Long>>()
    private val progress = mutableListOf<Triple<Long, Long, Boolean>>()
    private val stopped = mutableListOf<Triple<Long, Long, Long>>()

    private fun snapshot(
        itemId: Long,
        positionMs: Long,
        isPlaying: Boolean = true,
        loading: Boolean = false,
        durationMs: Long = 1_000L,
    ) = EmbySessionReporter.Snapshot(itemId, positionMs, durationMs, isPlaying, loading)

    /** 按顺序吐状态；用完最后一个就重复它，模拟「状态不再变化」 */
    private class ScriptedProbe(private val states: List<EmbySessionReporter.Snapshot?>) {
        private var index = 0
        fun next(): EmbySessionReporter.Snapshot? = states[minOf(index++, states.lastIndex)]
    }

    private fun reporter(probe: () -> EmbySessionReporter.Snapshot?) = EmbySessionReporter(
        scope = scope,
        stopScope = stopScope,
        probe = probe,
        reportStart = { id, pos -> started += id to pos; true },
        reportProgress = { id, pos, paused -> progress += Triple(id, pos, paused) },
        reportStopped = { id, pos, dur -> stopped += Triple(id, pos, dur) },
        pause = { },
    )

    @Test
    fun `start waits for loading to finish and reports the first real position`() {
        val probe = ScriptedProbe(
            listOf(
                snapshot(1L, 0L, loading = true),
                snapshot(1L, 0L, loading = true),
                snapshot(1L, 0L, loading = false),
                snapshot(1L, 500L, loading = false),
                snapshot(1L, 5_000L, isPlaying = true),
                snapshot(2L, 0L),
            )
        )
        reporter { probe.next() }.start(1L)

        assertEquals(listOf(1L to 500L), started)
        assertEquals(listOf(Triple(1L, 5_000L, false)), progress)
    }

    @Test
    fun `no report at all when the episode changes during loading`() {
        val probe = ScriptedProbe(
            listOf(
                snapshot(1L, 0L, loading = true),
                snapshot(2L, 0L),
            )
        )
        reporter { probe.next() }.start(1L)

        assertTrue(started.isEmpty())
        assertTrue(progress.isEmpty())
    }

    @Test
    fun `heartbeat marks paused when playback stopped`() {
        val probe = ScriptedProbe(
            listOf(
                snapshot(1L, 0L, loading = false),
                snapshot(1L, 100L, loading = false),
                snapshot(1L, 2_000L, isPlaying = false),
                snapshot(1L, 3_000L, isPlaying = true),
                snapshot(9L, 0L),
            )
        )
        reporter { probe.next() }.start(1L)

        assertEquals(
            listOf(Triple(1L, 2_000L, true), Triple(1L, 3_000L, false)),
            progress
        )
    }

    @Test
    fun `stop is skipped while loading or before playback started`() {
        val loading = reporter { snapshot(1L, 500L, loading = true) }
        loading.stop()
        val atZero = reporter { snapshot(1L, 0L) }
        atZero.stop()

        assertTrue(stopped.isEmpty())
    }

    @Test
    fun `stop reports the position it sees at that moment`() {
        reporter { snapshot(4L, 12_000L, durationMs = 45_000L) }.stop()
        assertEquals(listOf(Triple(4L, 12_000L, 45_000L)), stopped)
    }

    @Test
    fun `stop after a player is gone does nothing`() {
        reporter { null }.stop()
        assertTrue(stopped.isEmpty())
    }
}