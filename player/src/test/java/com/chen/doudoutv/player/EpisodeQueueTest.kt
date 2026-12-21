package com.chen.doudoutv.player

import com.chen.doudoutv.data.model.MediaEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 选集边界：首集 / 末集 / 电影 / 列表还没加载。
 *
 * 这些判断以前每个播放器各写一遍，最容易出的错是「末集还往下切」和
 * 「电影被当成剧集去找下一集」。
 */
class EpisodeQueueTest {

    private fun episode(id: Long) = MediaEntity(
        id = id,
        sourceId = 1L,
        uri = "",
        title = "E$id",
    )

    private val episodes = listOf(episode(10L), episode(11L), episode(12L))

    @Test
    fun `index of a missing or null current is minus one`() {
        assertEquals(1, EpisodeQueue.indexOf(episodes, 11L))
        assertEquals(-1, EpisodeQueue.indexOf(episodes, 99L))
        assertEquals(-1, EpisodeQueue.indexOf(episodes, null))
        assertEquals(-1, EpisodeQueue.indexOf(emptyList(), 10L))
    }

    @Test
    fun `next stops at the last episode`() {
        assertEquals(11L, EpisodeQueue.next(episodes, 10L)?.id)
        assertEquals(12L, EpisodeQueue.next(episodes, 11L)?.id)
        assertNull(EpisodeQueue.next(episodes, 12L))
    }

    @Test
    fun `previous stops at the first episode`() {
        assertEquals(11L, EpisodeQueue.previous(episodes, 12L)?.id)
        assertNull(EpisodeQueue.previous(episodes, 10L))
    }

    @Test
    fun `a movie that is not in the queue has no neighbours`() {
        assertNull(EpisodeQueue.next(episodes, 42L))
        assertNull(EpisodeQueue.previous(episodes, 42L))
        assertTrue(EpisodeQueue.neighbors(episodes, 42L).isEmpty())
        assertTrue(EpisodeQueue.neighbors(episodes, null).isEmpty())
    }

    @Test
    fun `neighbours shrink at both ends`() {
        assertEquals(listOf(11L), EpisodeQueue.neighbors(episodes, 10L).map { it.id })
        assertEquals(listOf(10L, 12L), EpisodeQueue.neighbors(episodes, 11L).map { it.id })
        assertEquals(listOf(11L), EpisodeQueue.neighbors(episodes, 12L).map { it.id })
    }

    @Test
    fun `prefetch only starts near the end of the episode`() {
        val dur = 45 * 60_000L
        assertFalse(EpisodeQueue.shouldPrefetch(dur, 0L))
        assertFalse(EpisodeQueue.shouldPrefetch(dur, dur - 120_000L))
        assertTrue(EpisodeQueue.shouldPrefetch(dur, dur - 90_000L))
        assertTrue(EpisodeQueue.shouldPrefetch(dur, dur - 1_000L))
    }

    @Test
    fun `unknown duration never triggers prefetch`() {
        assertFalse(EpisodeQueue.shouldPrefetch(0L, 0L))
        assertFalse(EpisodeQueue.shouldPrefetch(-1L, 0L))
    }
}