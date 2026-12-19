package com.chen.doudoutv.ui.player

import com.chen.doudoutv.data.tvbox.TvBoxClient.VodSkip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 跳过片头判定器：手动配置优先、协议区间逐条消费、每集只跳一次。
 *
 * 这个类早就是双端共用的，但一直没有测试；接入 P1 的片头片尾统一时补上，
 * 防止后续把片头配置迁移到共用控制器时改坏优先级或回拖重复跳。
 */
class SkipJumpControllerTest {

    private val skips = listOf(
        VodSkip("片头", 0L, 90_000L),
        VodSkip("广告", 600_000L, 630_000L),
    )

    private fun next(
        c: SkipJumpController,
        position: Long,
        introMs: Long = 0L,
        epId: Long = 1L,
        enabled: Boolean = true,
        isPlaying: Boolean = true,
        duration: Long = 1_800_000L,
        list: List<VodSkip> = emptyList(),
    ): Long? = c.nextJump(enabled, introMs, list, epId, position, duration, isPlaying)

    @Test
    fun `disabled paused or unknown duration never jumps`() {
        val c = SkipJumpController()
        assertNull(next(c, 10_000L, introMs = 90_000L, enabled = false))
        assertNull(next(c, 10_000L, introMs = 90_000L, isPlaying = false))
        assertNull(next(c, 10_000L, introMs = 90_000L, duration = 0L))
    }

    @Test
    fun `manual intro jumps once per episode`() {
        val c = SkipJumpController()
        assertEquals(90_000L, next(c, 10_000L, introMs = 90_000L))
        assertNull(next(c, 20_000L, introMs = 90_000L))
    }

    @Test
    fun `manual intro is consumed when resuming past the intro`() {
        val c = SkipJumpController()
        assertNull(next(c, 120_000L, introMs = 90_000L))
        assertNull(next(c, 10_000L, introMs = 90_000L))
    }

    @Test
    fun `manual intro wins over protocol skips`() {
        val c = SkipJumpController()
        assertEquals(45_000L, next(c, 10_000L, introMs = 45_000L, list = skips))
    }

    @Test
    fun `protocol skip jumps when entering its range`() {
        val c = SkipJumpController()
        assertNull(next(c, 500_000L, list = skips))
        assertEquals(630_000L, next(c, 610_000L, list = skips))
    }

    @Test
    fun `protocol skip at zero jumps immediately`() {
        val c = SkipJumpController()
        assertEquals(90_000L, next(c, 10_000L, list = skips))
    }

    @Test
    fun `protocol skips advance one by one`() {
        val c = SkipJumpController()
        assertEquals(90_000L, next(c, 10_000L, list = skips))
        assertNull(next(c, 100_000L, list = skips))
        assertEquals(630_000L, next(c, 610_000L, list = skips))
        assertNull(next(c, 640_000L, list = skips))
    }

    @Test
    fun `seeking back does not replay a consumed protocol skip`() {
        val c = SkipJumpController()
        assertEquals(90_000L, next(c, 10_000L, list = skips))
        assertNull(next(c, 10_000L, list = skips))
    }

    @Test
    fun `already passed protocols are consumed silently`() {
        val c = SkipJumpController()
        assertNull(next(c, 100_000L, list = skips))
        assertNull(next(c, 10_000L, list = skips))
        assertEquals(630_000L, next(c, 610_000L, list = skips))
    }

    @Test
    fun `switching episode resets consumption`() {
        val c = SkipJumpController()
        assertEquals(90_000L, next(c, 10_000L, introMs = 90_000L, epId = 1L))
        assertNull(next(c, 20_000L, introMs = 90_000L, epId = 1L))
        assertEquals(90_000L, next(c, 10_000L, introMs = 90_000L, epId = 2L))
    }

    @Test
    fun `empty skip list does nothing`() {
        val c = SkipJumpController()
        assertNull(next(c, 10_000L, list = emptyList()))
    }
}
