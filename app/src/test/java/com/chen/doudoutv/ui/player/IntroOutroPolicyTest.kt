package com.chen.doudoutv.ui.player

import com.chen.doudoutv.ui.player.IntroOutroPolicy.IntroPositionIssue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 片头 / 片尾配置校验与存储键：双端共用的边界口径。
 */
class IntroOutroPolicyTest {

    @Test
    fun `intro position between one second and ten minutes is accepted`() {
        assertNull(IntroOutroPolicy.introPositionIssue(1_000L))
        assertNull(IntroOutroPolicy.introPositionIssue(60_000L))
        assertNull(IntroOutroPolicy.introPositionIssue(600_000L))
    }

    @Test
    fun `intro position under one second is too early`() {
        assertEquals(IntroPositionIssue.TooEarly, IntroOutroPolicy.introPositionIssue(0L))
        assertEquals(IntroPositionIssue.TooEarly, IntroOutroPolicy.introPositionIssue(999L))
    }

    @Test
    fun `intro position over ten minutes is too late`() {
        assertEquals(IntroPositionIssue.TooLate, IntroOutroPolicy.introPositionIssue(600_001L))
    }

    @Test
    fun `intro issue messages keep the original wording`() {
        assertEquals(
            "片头位置超过 10 分钟，请回退到片头附近再设置",
            IntroOutroPolicy.introPositionMessage(IntroPositionIssue.TooLate)
        )
        assertEquals(
            "等画面播到片头结尾时再按",
            IntroOutroPolicy.introPositionMessage(IntroPositionIssue.TooEarly)
        )
    }

    @Test
    fun `outro position must be inside the duration`() {
        assertEquals(90_000L, IntroOutroPolicy.safeOutroPosition(90_000L, 120_000L))
        assertEquals(120_000L, IntroOutroPolicy.safeOutroPosition(120_000L, 120_000L))
        assertEquals(0L, IntroOutroPolicy.safeOutroPosition(120_001L, 120_000L))
        assertEquals(0L, IntroOutroPolicy.safeOutroPosition(0L, 120_000L))
        assertEquals(0L, IntroOutroPolicy.safeOutroPosition(90_000L, 0L))
        assertEquals(0L, IntroOutroPolicy.safeOutroPosition(-1L, 120_000L))
    }

    @Test
    fun `outro key is scoped by series`() {
        assertEquals("outro_pos_tvbox:1:series", IntroOutroPolicy.outroKey("tvbox:1:series"))
    }
}
