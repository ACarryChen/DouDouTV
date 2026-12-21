package com.chen.doudoutv.data.tmdb

import org.junit.Assert.assertEquals
import org.junit.Test

class TmdbPosterPickerTest {

    @Test
    fun `primary poster is always first and duplicates are removed`() {
        val result = TmdbClient.pickPosterPaths(
            primaryPath = "/main.jpg",
            candidates = listOf(
                TmdbClient.PosterCandidate("/other.jpg", score = 8.0, votes = 100),
                TmdbClient.PosterCandidate("/main.jpg", score = 9.9, votes = 999),
                TmdbClient.PosterCandidate("/other.jpg", score = 7.0, votes = 200)
            )
        )
        assertEquals(listOf("/main.jpg", "/other.jpg"), result)
    }

    @Test
    fun `remaining posters sorted by score then votes`() {
        val result = TmdbClient.pickPosterPaths(
            primaryPath = "/main.jpg",
            candidates = listOf(
                TmdbClient.PosterCandidate("/low.jpg", score = 5.0, votes = 500),
                TmdbClient.PosterCandidate("/tie-low.jpg", score = 7.0, votes = 10),
                TmdbClient.PosterCandidate("/tie-high.jpg", score = 7.0, votes = 80),
                TmdbClient.PosterCandidate("/top.jpg", score = 8.5, votes = 1)
            )
        )
        assertEquals(
            listOf("/main.jpg", "/top.jpg", "/tie-high.jpg", "/tie-low.jpg", "/low.jpg"),
            result
        )
    }

    @Test
    fun `blank paths are ignored and limit is honored`() {
        val candidates = (1..12).map {
            TmdbClient.PosterCandidate("/p$it.jpg", score = it.toDouble(), votes = it)
        } + listOf(
            TmdbClient.PosterCandidate("", score = 100.0, votes = 100),
            TmdbClient.PosterCandidate("   ", score = 99.0, votes = 99)
        )
        val result = TmdbClient.pickPosterPaths("/main.jpg", candidates, max = 5)
        assertEquals(5, result.size)
        assertEquals("/main.jpg", result.first())
        assertEquals(listOf("/p12.jpg", "/p11.jpg", "/p10.jpg", "/p9.jpg"), result.drop(1))
    }

    @Test
    fun `blank primary falls back to candidate order`() {
        val result = TmdbClient.pickPosterPaths(
            primaryPath = "  ",
            candidates = listOf(
                TmdbClient.PosterCandidate(" /a.jpg ", score = 6.0, votes = 1),
                TmdbClient.PosterCandidate("/b.jpg", score = 9.0, votes = 1)
            )
        )
        assertEquals(listOf("/b.jpg", "/a.jpg"), result)
    }

    @Test
    fun `default max keeps at most eight posters`() {
        val candidates = (1..20).map { TmdbClient.PosterCandidate("/p$it.jpg", score = 0.0, votes = it) }
        val result = TmdbClient.pickPosterPaths("/main.jpg", candidates)
        assertEquals(TmdbClient.MAX_POSTERS, result.size)
        assertEquals("/main.jpg", result.first())
    }
}
