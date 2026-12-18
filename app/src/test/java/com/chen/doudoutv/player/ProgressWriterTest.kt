package com.chen.doudoutv.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 进度落盘的三条规则：装载中不写、5 秒节流、强制写绕过。
 *
 * 这三条以前分别写在手机端和电视端的 saveProgress 里，靠「退出播放器看续播位置对不对」
 * 来验证。现在规则只有一份，这里按输入输出钉住。
 */
class ProgressWriterTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val writes = mutableListOf<Triple<Long, Long, Long>>()
    private var now = 100_000L

    private val writer = ProgressWriter(
        scope = scope,
        write = { id, pos, dur -> writes += Triple(id, pos, dur) },
        clock = { now },
        minIntervalMs = 5_000L,
    )

    @Test
    fun `first write goes through`() {
        assertTrue(writer.save(itemId = 7L, positionMs = 1_000L, durationMs = 90_000L, force = false, loading = false))
        assertEquals(listOf(Triple(7L, 1_000L, 90_000L)), writes)
    }

    @Test
    fun `writes inside the interval are dropped`() {
        writer.save(7L, 1_000L, 90_000L, force = false, loading = false)
        now += 2_000L
        assertFalse(writer.save(7L, 3_000L, 90_000L, force = false, loading = false))
        assertEquals(1, writes.size)
    }

    @Test
    fun `writes resume after the interval`() {
        writer.save(7L, 1_000L, 90_000L, force = false, loading = false)
        now += 5_000L
        assertTrue(writer.save(7L, 8_000L, 90_000L, force = false, loading = false))
        assertEquals(listOf(Triple(7L, 1_000L, 90_000L), Triple(7L, 8_000L, 90_000L)), writes)
    }

    @Test
    fun `force bypasses the throttle`() {
        writer.save(7L, 1_000L, 90_000L, force = false, loading = false)
        now += 100L
        assertTrue(writer.save(7L, 1_100L, 90_000L, force = true, loading = false))
        assertEquals(2, writes.size)
    }

    @Test
    fun `nothing is written while the player is loading`() {
        assertFalse(writer.save(7L, 1_000L, 90_000L, force = true, loading = true))
        assertTrue(writes.isEmpty())
    }

    @Test
    fun `a failed write never reaches the player`() {
        val throwing = ProgressWriter(
            scope = scope,
            write = { _, _, _ -> error("db is locked") },
            clock = { now },
        )
        assertTrue(throwing.save(7L, 1_000L, 90_000L, force = true, loading = false))
    }

    @Test
    fun `duration is omitted when the player has not reported one`() {
        writer.save(7L, 1_000L, 0L, force = true, loading = false)
        assertEquals(0L, writes.single().third)
    }
}