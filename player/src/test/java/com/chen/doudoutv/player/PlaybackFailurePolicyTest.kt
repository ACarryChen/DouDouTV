package com.chen.doudoutv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 播放失败口径：死链状态、片尾容错窗口、错误码翻译。
 */
class PlaybackFailurePolicyTest {

    @Test
    fun `404 403 412 are dead statuses`() {
        assertTrue(PlaybackFailurePolicy.isDeadStatus("HTTP 404: gone"))
        assertTrue(PlaybackFailurePolicy.isDeadStatus("HTTP 403: forbidden"))
        assertTrue(PlaybackFailurePolicy.isDeadStatus("HTTP 412: precondition"))
    }

    @Test
    fun `other http and blank messages are not dead statuses`() {
        assertFalse(PlaybackFailurePolicy.isDeadStatus("HTTP 500: boom"))
        assertFalse(PlaybackFailurePolicy.isDeadStatus("HTTP 405: method"))
        assertFalse(PlaybackFailurePolicy.isDeadStatus(null))
        assertFalse(PlaybackFailurePolicy.isDeadStatus(""))
    }

    @Test
    fun `tail error starts within five seconds of the end`() {
        val dur = 120_000L
        assertFalse(PlaybackFailurePolicy.isTailSourceError(dur, 100_000L, 100_000L))
        assertFalse(PlaybackFailurePolicy.isTailSourceError(dur, dur - 5_001L, dur - 5_001L))
        assertTrue(PlaybackFailurePolicy.isTailSourceError(dur, dur - 5_000L, dur - 5_000L))
        assertTrue(PlaybackFailurePolicy.isTailSourceError(dur, dur - 100L, dur - 100L))
    }

    @Test
    fun `buffered position counts as having reached the tail`() {
        val dur = 120_000L
        assertTrue(PlaybackFailurePolicy.isTailSourceError(dur, 30_000L, dur - 1_000L))
        assertFalse(PlaybackFailurePolicy.isTailSourceError(dur, 30_000L, 100_000L))
    }

    @Test
    fun `unknown duration is never a tail error`() {
        assertFalse(PlaybackFailurePolicy.isTailSourceError(0L, 0L, 0L))
        assertFalse(PlaybackFailurePolicy.isTailSourceError(-1L, 100L, 100L))
    }

    @Test
    fun `tail tolerance is configurable`() {
        assertTrue(PlaybackFailurePolicy.isTailSourceError(10_000L, 8_000L, 8_000L, toleranceMs = 2_000L))
        assertFalse(PlaybackFailurePolicy.isTailSourceError(10_000L, 7_999L, 7_999L, toleranceMs = 2_000L))
    }

    @Test
    fun `dead statuses are translated verbatim`() {
        assertEquals(
            "HTTP 404: 该资源已失效",
            PlaybackFailurePolicy.translate("ERROR_CODE_IO_BAD_HTTP_STATUS", "HTTP 404: 该资源已失效")
        )
        assertEquals(
            "HTTP 403: 访问被拒绝",
            PlaybackFailurePolicy.translate("ERROR_CODE_IO_BAD_HTTP_STATUS", "HTTP 403: 访问被拒绝")
        )
        assertEquals(
            "HTTP 412: 访问被拒绝",
            PlaybackFailurePolicy.translate("ERROR_CODE_IO_BAD_HTTP_STATUS", "HTTP 412: 访问被拒绝")
        )
    }

    @Test
    fun `bad http without a specific cause falls back to source unavailable`() {
        assertEquals(
            "视频源不可用，请检查来源或切换其他线路",
            PlaybackFailurePolicy.translate("ERROR_CODE_IO_BAD_HTTP_STATUS", null)
        )
        assertEquals(
            "视频源不可用，请检查来源或切换其他线路",
            PlaybackFailurePolicy.translate("ERROR_CODE_IO_BAD_HTTP_STATUS", "HTTP 500")
        )
    }

    @Test
    fun `corrupt container data is translated to incomplete file hint`() {
        assertEquals(
            "视频文件不完整（读到损坏数据），可换一条线路试试",
            PlaybackFailurePolicy.translate("ERROR_CODE_PARSING_CONTAINER_MALFORMED", "varint too long")
        )
        assertEquals(
            "视频文件不完整（读到损坏数据），可换一条线路试试",
            PlaybackFailurePolicy.translate("ERROR_CODE_PARSING_CONTAINER_MALFORMED", "EOF found")
        )
    }

    @Test
    fun `io and container error codes get dedicated messages`() {
        assertEquals(
            "网络连接异常，请检查网络设置",
            PlaybackFailurePolicy.translate("ERROR_CODE_IO_UNSPECIFIED", null)
        )
        assertEquals(
            "视频格式不支持",
            PlaybackFailurePolicy.translate("ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED", null)
        )
    }

    @Test
    fun `unknown error falls back to code name`() {
        assertEquals(
            "播放失败：ERROR_CODE_DECODING_FAILED",
            PlaybackFailurePolicy.translate("ERROR_CODE_DECODING_FAILED", "decoder error")
        )
        assertEquals("播放失败：", PlaybackFailurePolicy.translate("", null))
    }

    @Test
    fun `cause message wins over generic code mapping`() {
        assertEquals(
            "HTTP 404: gone",
            PlaybackFailurePolicy.translate("ERROR_CODE_IO_UNSPECIFIED", "HTTP 404: gone")
        )
        assertEquals(
            "视频源不可用，请检查来源或切换其他线路",
            PlaybackFailurePolicy.translate("ERROR_CODE_IO_BAD_HTTP_STATUS", "下载被中断 varint")
        )
    }
}
