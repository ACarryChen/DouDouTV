package com.chen.doudoutv.ui.player

import com.chen.doudoutv.ui.player.OutroSkipController.Action
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 跳过片尾状态机：倒计时进入 / 撤销、到点只切一次、条件不满足不动作。
 *
 * 这段以前在两个播放器的 500ms ticker 里各写一份，只能靠等到片尾看真机；
 * 现在把输入（位置、开关、是否有下一集）和输出（提示秒数 / 切集 / 清提示）直接钉住。
 */
class OutroSkipControllerTest {

    private val outroPos = 100_000L
    private val duration = 120_000L

    private fun next(
        controller: OutroSkipController,
        position: Long,
        episodeId: Long = 1L,
        enabled: Boolean = true,
        isPlaying: Boolean = true,
        outroMs: Long = outroPos,
        hasNext: Boolean = true,
        dur: Long = duration,
    ): Action = controller.nextAction(
        enabled = enabled,
        episodeId = episodeId,
        positionMs = position,
        durationMs = dur,
        isPlaying = isPlaying,
        outroPositionMs = outroMs,
        hasNext = hasNext,
    )

    @Test
    fun `far from outro does nothing`() {
        val c = OutroSkipController()
        assertEquals(Action.None, next(c, 50_000L))
    }

    @Test
    fun `entering the window returns ceiling countdown seconds`() {
        val c = OutroSkipController(leadMs = 5_000L)
        assertEquals(Action.Countdown(5), next(c, 95_000L))
        assertEquals(Action.Countdown(1), next(c, 99_001L))
        assertEquals(Action.Countdown(1), next(c, 99_999L))
    }

    @Test
    fun `reaching the outro fires next only once`() {
        val c = OutroSkipController()
        assertEquals(Action.Countdown(2), next(c, 98_000L))
        assertEquals(Action.FireNext, next(c, 100_000L))
        assertEquals(Action.None, next(c, 100_500L))
    }

    @Test
    fun `seeking back out of the window clears the countdown`() {
        val c = OutroSkipController()
        assertEquals(Action.Countdown(3), next(c, 97_500L))
        assertEquals(Action.ClearCountdown, next(c, 80_000L))
        assertEquals(Action.None, next(c, 80_500L))
    }

    @Test
    fun `seeking back in after firing does not fire again`() {
        val c = OutroSkipController()
        assertEquals(Action.Countdown(1), next(c, 99_500L))
        assertEquals(Action.FireNext, next(c, 100_000L))
        assertEquals(Action.Countdown(2), next(c, 98_000L))
        assertEquals(Action.None, next(c, 100_000L))
    }

    @Test
    fun `reset allows the same episode to fire again`() {
        val c = OutroSkipController()
        assertEquals(Action.Countdown(1), next(c, 99_500L))
        assertEquals(Action.FireNext, next(c, 100_000L))
        c.reset()
        assertEquals(Action.Countdown(1), next(c, 99_500L))
        assertEquals(Action.FireNext, next(c, 100_000L))
    }

    @Test
    fun `switching episode without reset starts a fresh countdown`() {
        val c = OutroSkipController()
        assertEquals(Action.Countdown(1), next(c, 99_500L, episodeId = 1L))
        assertEquals(Action.Countdown(2), next(c, 98_000L, episodeId = 2L))
        assertEquals(Action.FireNext, next(c, 100_000L, episodeId = 2L))
    }

    @Test
    fun `disabled paused unknown duration or no next episode stays silent`() {
        val c = OutroSkipController()
        assertEquals(Action.None, next(c, 99_500L, enabled = false))
        assertEquals(Action.None, next(c, 99_500L, isPlaying = false))
        assertEquals(Action.None, next(c, 99_500L, dur = 0L))
        assertEquals(Action.None, next(c, 99_500L, outroMs = 0L))
        assertEquals(Action.None, next(c, 99_500L, hasNext = false))
        assertEquals(Action.None, next(c, 100_000L, hasNext = false))
    }

    @Test
    fun `pausing during countdown keeps the countdown state`() {
        val c = OutroSkipController()
        assertEquals(Action.Countdown(2), next(c, 98_000L))
        assertEquals(Action.None, next(c, 98_000L, isPlaying = false))
        assertEquals(Action.Countdown(2), next(c, 98_000L))
    }

    @Test
    fun `a very short outro still counts down once inside the position range`() {
        val c = OutroSkipController(leadMs = 5_000L)
        assertEquals(Action.Countdown(1), next(c, 1_500L, outroMs = 2_000L))
        assertEquals(Action.FireNext, next(c, 2_000L, outroMs = 2_000L))
    }

    @Test
    fun `firing without a prior countdown is ignored`() {
        val c = OutroSkipController()
        assertEquals(Action.None, next(c, 100_000L))
    }
}
